package linknote.ui;

import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextArea;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import linknote.ai.AIClient;
import linknote.ai.AIService;
import linknote.ai.AITask;
import linknote.ai.NoteSnapshot;
import linknote.ai.PaperTask;
import linknote.ai.ReadingTask;
import linknote.model.PaperData;
import linknote.model.PaperField;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ForkJoinPool;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;

public final class AIPanel extends Stage {
    public record Context(NoteSnapshot snapshot, String title, String sourceText, String sourceLabel, PaperData paper) { }

    @FunctionalInterface
    public interface Adopter {
        void save(List<PaperTask.Suggestion> selected, PaperTask.Scope scope, String materialToAppend, boolean mock)
                throws IOException;
    }

    private final Context context;
    private final BooleanSupplier current;
    private final Adopter adopter;
    private final Function<String, AIClient> makeMock;
    private final AISettings settings;
    private final TextArea material = new TextArea();
    private final MarkdownReadView materialPreview = new MarkdownReadView("ai-material-preview");
    private final Tab previewTab = new Tab("预览", materialPreview.view());
    private final Tab rawTab = new Tab("Markdown 原文", material);
    private final ComboBox<String> mode = new ComboBox<>(FXCollections.observableArrayList("真实 API", "Mock"));
    private final ComboBox<PaperTask.Scope> scope = new ComboBox<>(
            FXCollections.observableArrayList(PaperTask.Scope.values()));
    private final Map<PaperField, CheckBox> requested = new LinkedHashMap<>();
    private final Map<PaperTask.Suggestion, CheckBox> proposed = new LinkedHashMap<>();
    private final Label sending = new Label();
    private final Label status = new Label();
    private final VBox output = new VBox(10);
    private final Button run = new Button("确认并执行");
    private final Button cancel = new Button("取消");
    private final Button apply = new Button("保存选中字段");
    private final CheckBox append = new CheckBox("同时将材料追加到正文");
    private CompletableFuture<?> ongoing;
    private AIService service;

    public AIPanel(Stage owner, Context context, BooleanSupplier current, Adopter adopter,
                   Function<String, AIClient> makeMock, boolean preferMock, Runnable openHelp) {
        this.context = context;
        this.current = current;
        this.adopter = adopter;
        this.makeMock = makeMock;
        settings = new AISettings(preferMock);
        initOwner(owner);
        setTitle((paper() ? "AI 论文提取" : "AI 总结") + " · " + context.title());
        mode.setId("ai-mode");
        mode.setValue(preferMock || !settings.hasKey() ? "Mock" : "真实 API");
        scope.setId("ai-scope");
        scope.setValue(PaperTask.Scope.ABSTRACT);
        material.setId("ai-material");
        material.setText(context.sourceText());
        material.setPromptText("在此粘贴论文摘要或正文");
        material.setEditable(paper());
        material.setWrapText(true);
        material.setPrefRowCount(6);
        var materialTabs = new TabPane(previewTab, rawTab);
        materialTabs.setId("ai-material-tabs");
        materialTabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        materialTabs.setPrefHeight(170);
        materialTabs.getSelectionModel().select(paper() ? rawTab : previewTab);
        previewTab.selectedProperty().addListener((obs, before, selected) -> {
            if (selected) {
                showMaterial();
            }
        });
        sending.setWrapText(true);
        status.setId("ai-status");
        status.setWrapText(true);
        run.setId("ai-send");
        cancel.setId("ai-cancel");
        apply.setId("ai-adopt");
        append.setId("ai-append-material");
        cancel.setDisable(true);
        apply.setDisable(true);
        settings.setMaxHeight(Region.USE_PREF_SIZE);
        Node resultArea = output;
        if (paper()) {
            var resultScroll = new ScrollPane(output);
            resultScroll.setFitToWidth(true);
            resultScroll.setPrefViewportHeight(210);
            resultArea = resultScroll;
        }
        VBox.setVgrow(resultArea, Priority.ALWAYS);
        var help = new Button("帮助");
        help.setId("ai-help");
        help.setOnAction(event -> openHelp.run());
        var options = new HBox(9, new Label("调用模式"), mode, help);
        var root = new VBox(9, options, settings);
        if (paper()) {
            root.getChildren().addAll(new HBox(9, new Label("材料范围"), scope), selectFields());
        }
        root.getChildren().addAll(sending, materialTabs, new HBox(9, run, cancel), status, resultArea);
        root.setPadding(new Insets(14));
        var scene = new Scene(root, 660, paper() ? 655 : 490);
        scene.getStylesheets().addAll(owner.getScene().getStylesheets());
        setScene(scene);
        setMinWidth(510);
        run.setOnAction(event -> send());
        cancel.setOnAction(event -> cancelRequest());
        mode.valueProperty().addListener((obs, before, after) -> inputChanged());
        scope.valueProperty().addListener((obs, before, after) -> inputChanged());
        material.textProperty().addListener((obs, before, after) -> {
            inputChanged();
            if (previewTab.isSelected()) {
                showMaterial();
            }
        });
        settings.onChange(this::inputChanged);
        setOnHidden(event -> cancelRequest());
        updateRange();
        if (previewTab.isSelected()) {
            showMaterial();
        }
    }

    private Node selectFields() {
        var grid = new FlowPane(10, 5);
        for (PaperField field : PaperField.values()) {
            var check = new CheckBox(field.label());
            check.setId("ai-field-" + field.key());
            check.setSelected(field == PaperField.QUESTION || field == PaperField.METHOD
                    || field == PaperField.CONTRIBUTIONS || field == PaperField.LIMITATIONS);
            check.selectedProperty().addListener((obs, before, after) -> inputChanged());
            requested.put(field, check);
            grid.getChildren().add(check);
        }
        return grid;
    }

    public void documentChanged() {
        if (isShowing() && !current.getAsBoolean()) {
            apply.setDisable(true);
            run.setDisable(true);
            status.setText("原笔记已变化。结果可供查看，重新打开 AI 面板可处理当前版本。");
        }
    }

    private void updateRange() {
        String range = paper() ? "粘贴的" + scope.getValue() : context.sourceLabel();
        String target = mock() ? "Mock · 本机模拟" : settings.targetLabel();
        sending.setText("待处理 " + range + " · " + material.getText().length() + " 字符 · " + target);
    }

    private void showMaterial() {
        String source = material.getText();
        if (source.isBlank()) {
            source = "请先提供待处理的文本。";
        } else if (source.length() > AITask.MATERIAL_LIMIT) {
            source = "材料超过 12000 字符。请切换到「Markdown 原文」查看，缩小选区或减少粘贴的内容。";
        }
        materialPreview.show(source);
    }

    private void inputChanged() {
        updateRange();
        if (ongoing == null && !output.getChildren().isEmpty()) {
            clearResult();
            status.setText("任务输入或设置已变化，请重新执行。");
        }
    }

    private void send() {
        if (ongoing != null || !current.getAsBoolean()) {
            return;
        }
        try {
            String text = material.getText();
            if (paper()) {
                var selected = requested.entrySet().stream().filter(entry -> entry.getValue().isSelected())
                        .map(Map.Entry::getKey).toList();
                var task = new PaperTask(text, scope.getValue(), selected);
                start(task, mock() ? task.mockAnswer() : null, result -> showSuggestions(task, result));
            } else {
                start(new ReadingTask(text), mock() ? "Mock 总结 · " + previewExcerpt(text) : null,
                        this::showSummary);
            }
        } catch (IllegalArgumentException invalid) {
            status.setText(invalid.getMessage());
            if (!mock() && !settings.hasKey()) {
                settings.setExpanded(true);
            }
        }
    }

    private static String previewExcerpt(String text) {
        int end = text.offsetByCodePoints(0, Math.min(110, text.codePointCount(0, text.length())));
        return text.substring(0, end).strip();
    }

    private <R> void start(AITask<R> task, String mockAnswer, Consumer<AIService.Result<R>> show) {
        boolean useMock = mock();
        AIClient client = useMock ? makeMock.apply(mockAnswer) : settings.connect();
        service = new AIService(client, ForkJoinPool.commonPool(), useMock);
        CompletableFuture<AIService.Result<R>> request;
        try {
            request = service.submit(task, context.snapshot());
        } catch (RuntimeException failure) {
            finishRequest();
            throw new IllegalArgumentException("无法启动 AI 请求，请检查连接设置。");
        }
        clearResult();
        setBusy(true);
        status.setText(useMock ? "Mock · 正在处理" : "正在等待模型回答");
        ongoing = request;
        request.whenComplete((result, failure) -> Platform.runLater(() -> {
            if (ongoing != request || !isShowing()) {
                return;
            }
            finishRequest();
            if (failure != null) {
                status.setText((useMock ? "Mock · " : "") + AIService.errorMessage(failure));
            } else {
                show.accept(result);
                documentChanged();
            }
        }));
    }

    private void showSummary(AIService.Result<String> result) {
        status.setText(result.mock() ? "Mock · 总结已返回" : "总结已返回");
        var summary = new MarkdownReadView("ai-summary");
        summary.show(result.value());
        VBox.setVgrow(summary.view(), Priority.ALWAYS);
        var copy = new Button("复制总结");
        copy.setOnAction(event -> {
            var content = new ClipboardContent();
            content.putString(result.value());
            Clipboard.getSystemClipboard().setContent(content);
        });
        output.getChildren().setAll(summary.view(), copy);
    }

    private void showSuggestions(PaperTask task, AIService.Result<List<PaperTask.Suggestion>> result) {
        status.setText((result.mock() ? "Mock · " : "") + "基于" + task.scope() + "提取。请逐项审核。");
        for (PaperTask.Suggestion suggestion : result.value()) {
            var field = suggestion.field();
            var take = new CheckBox(field.label());
            take.setId("ai-take-" + field.key());
            take.setDisable(!suggestion.known() || field == PaperField.TITLE);
            take.selectedProperty().addListener((obs, before, after) -> updateApply());
            proposed.put(suggestion, take);
            String previous = displayValue(field == PaperField.TITLE ? context.title() : field.value(context.paper()));
            String description = "原值：" + previous + "\n建议：" + displayValue(suggestion.value());
            if (suggestion.known()) {
                description += "\n原文依据：" + suggestion.evidence() + "（未核验）";
                if (field == PaperField.TITLE) {
                    description += "\n如需采用标题，请使用笔记的「重命名」。";
                }
            }
            var detail = new Label(description);
            detail.setWrapText(true);
            var row = new VBox(4, take, detail);
            row.setPadding(new Insets(4, 5, 7, 5));
            output.getChildren().add(row);
        }
        append.setSelected(false);
        apply.setOnAction(event -> adopt(task, result.mock()));
        output.getChildren().addAll(append, new Label("确认后会保存当前 Paper 草稿及勾选字段。"), apply);
        updateApply();
    }

    private void adopt(PaperTask task, boolean mock) {
        if (!current.getAsBoolean()) {
            documentChanged();
            return;
        }
        var selected = proposed.entrySet().stream().filter(entry -> entry.getValue().isSelected())
                .map(Map.Entry::getKey).toList();
        if (selected.isEmpty()) {
            return;
        }
        try {
            adopter.save(selected, task.scope(), append.isSelected() ? task.material() : null, mock);
            apply.setDisable(true);
            proposed.values().forEach(check -> check.setDisable(true));
            append.setDisable(true);
            status.setText(mock ? "Mock · 已保存选中字段" : "已保存选中字段");
        } catch (IOException failure) {
            status.setText("保存失败，建议与原草稿已保留。 " + failure.getMessage());
        }
    }

    private static String displayValue(Object value) {
        return value == null || (value instanceof List<?> list && list.isEmpty()) ? "未知" : value.toString();
    }

    private void clearResult() {
        output.getChildren().clear();
        proposed.clear();
        apply.setDisable(true);
        append.setDisable(false);
    }

    private void updateApply() {
        apply.setDisable(!current.getAsBoolean() || proposed.values().stream().noneMatch(CheckBox::isSelected));
    }

    private boolean paper() {
        return context.paper() != null;
    }

    private boolean mock() {
        return "Mock".equals(mode.getValue());
    }

    private void setBusy(boolean busy) {
        run.setDisable(busy || !current.getAsBoolean());
        cancel.setDisable(!busy);
        mode.setDisable(busy);
        settings.setDisable(busy);
        material.setEditable(!busy && paper());
        scope.setDisable(busy);
        requested.values().forEach(check -> check.setDisable(busy));
    }

    private void finishRequest() {
        ongoing = null;
        if (service != null) {
            service.close();
            service = null;
        }
        setBusy(false);
    }

    private void cancelRequest() {
        if (ongoing == null) {
            return;
        }
        var request = ongoing;
        ongoing = null;
        request.cancel(true);
        finishRequest();
        status.setText("已取消。");
    }
}
