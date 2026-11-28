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
import linknote.ai.CompletionTask;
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
    public record FormulaInput(String left, String right, boolean display, FormulaAdopter adopter) { }

    @FunctionalInterface
    public interface Adopter {
        void save(List<PaperTask.Suggestion> selected, PaperTask.Scope scope, String materialToAppend, boolean mock)
                throws IOException;
    }

    @FunctionalInterface
    public interface FormulaAdopter {
        void insert(String suggestion, boolean mock) throws IOException;
    }

    private final Context context;
    private final BooleanSupplier current;
    private final Adopter adopter;
    private final FormulaInput formula;
    private final Function<String, AIClient> makeMock;
    private final AISettings settings;
    private final TextArea material = new TextArea();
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
        this(owner, context, current, adopter, null, makeMock, preferMock, openHelp);
    }

    public AIPanel(Stage owner, Context context, BooleanSupplier current, FormulaInput formula,
                   Function<String, AIClient> makeMock, boolean preferMock, Runnable openHelp) {
        this(owner, context, current, null, formula, makeMock, preferMock, openHelp);
    }

    private AIPanel(Stage owner, Context context, BooleanSupplier current, Adopter adopter, FormulaInput formula,
                    Function<String, AIClient> makeMock, boolean preferMock, Runnable openHelp) {
        this.context = context;
        this.current = current;
        this.adopter = adopter;
        this.formula = formula;
        this.makeMock = makeMock;
        settings = new AISettings(preferMock);
        initOwner(owner);
        String action = formula != null ? "AI 公式补全" : paper() ? "AI 论文提取" : "AI 总结";
        setTitle(action + " · " + context.title());
        mode.setId("ai-mode");
        mode.setValue(preferMock || !settings.hasKey() ? "Mock" : "真实 API");
        scope.setId("ai-scope");
        scope.setValue(PaperTask.Scope.ABSTRACT);
        material.setId("ai-material");
        material.setText(context.sourceText());
        material.setPromptText(formula == null ? "在此粘贴论文摘要或正文" : "可选，粘贴确认要发送的邻近说明");
        material.setEditable(paper() || formula != null);
        material.setWrapText(true);
        material.setPrefRowCount(formula == null ? 6 : 2);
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
        root.getChildren().addAll(sending, formula == null ? materialTabs() : formulaMaterial(),
                new HBox(9, run, cancel), status, resultArea);
        root.setPadding(new Insets(14));
        var scene = new Scene(root, 660, formula != null ? 610 : paper() ? 655 : 490);
        scene.getStylesheets().addAll(owner.getScene().getStylesheets());
        setScene(scene);
        setMinWidth(510);
        run.setOnAction(event -> send());
        cancel.setOnAction(event -> cancelRequest());
        mode.valueProperty().addListener((obs, before, after) -> inputChanged());
        scope.valueProperty().addListener((obs, before, after) -> inputChanged());
        material.textProperty().addListener((obs, before, after) -> inputChanged());
        settings.onChange(this::inputChanged);
        setOnHidden(event -> cancelRequest());
        updateRange();
    }

    private TabPane materialTabs() {
        var preview = new MarkdownReadView("ai-material-preview");
        var previewTab = new Tab("预览", preview.view());
        var rawTab = new Tab("Markdown 原文", material);
        var tabs = new TabPane(previewTab, rawTab);
        tabs.setId("ai-material-tabs");
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        tabs.setPrefHeight(170);
        tabs.getSelectionModel().select(paper() ? rawTab : previewTab);
        previewTab.selectedProperty().addListener((obs, before, selected) -> {
            if (selected) {
                showMaterial(preview);
            }
        });
        material.textProperty().addListener((obs, before, after) -> {
            if (previewTab.isSelected()) {
                showMaterial(preview);
            }
        });
        if (previewTab.isSelected()) {
            showMaterial(preview);
        }
        return tabs;
    }

    private Node formulaMaterial() {
        var left = new VBox(4, new Label("光标前"), sourceBox("ai-formula-left", formula.left()));
        var right = new VBox(4, new Label("光标后"), sourceBox("ai-formula-right", formula.right()));
        HBox.setHgrow(left, Priority.ALWAYS);
        HBox.setHgrow(right, Priority.ALWAYS);
        return new VBox(5, new HBox(8, left, right), new Label("补充说明（可选）"), material);
    }

    private static TextArea sourceBox(String id, String value) {
        var source = new TextArea(value);
        source.setId(id);
        source.setEditable(false);
        source.setWrapText(true);
        source.setPrefRowCount(2);
        return source;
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
            if (formula != null) {
                cancelRequest();
                clearResult();
                run.setDisable(true);
                status.setText("公式目标已变化，请在当前公式重新发起补全。");
                return;
            }
            apply.setDisable(true);
            run.setDisable(true);
            status.setText("原笔记已变化。结果可供查看，重新打开 AI 面板可处理当前版本。");
        }
    }

    private void updateRange() {
        String range = paper() ? "粘贴的" + scope.getValue() : context.sourceLabel();
        String target = mock() ? "Mock · 本机模拟" : settings.targetLabel();
        int length = material.getText().length();
        if (formula != null) {
            length += formula.left().length() + formula.right().length();
        }
        sending.setText("待处理 " + range + " · " + length + " 字符 · " + target);
    }

    private void showMaterial(MarkdownReadView materialPreview) {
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
            if (formula != null) {
                var task = new CompletionTask(formula.left(), formula.right(), text, formula.display());
                start(task, mock() ? task.mockAnswer() : null, this::showCompletion);
            } else if (paper()) {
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

    private void showCompletion(AIService.Result<CompletionTask.CompletionResult> result) {
        if (!current.getAsBoolean()) {
            return;
        }
        String modeLabel = result.mock() ? "Mock · " : "";
        if (!result.value().hasSuggestion()) {
            status.setText(modeLabel + "模型没有给出明确补全。可补充说明后再试。");
            return;
        }
        String insertion = result.value().insertion();
        String combined = formula.left() + insertion + formula.right();
        var preview = new MarkdownReadView("ai-formula-preview");
        VBox.setVgrow(preview.view(), Priority.ALWAYS);
        output.getChildren().setAll(new Label("补全后的 LaTeX"), sourceBox("ai-formula-source", combined),
                preview.view(), apply);
        apply.setText("确认插入");
        apply.setOnAction(event -> adoptFormula(insertion, result.mock()));
        status.setText(modeLabel + "正在验证公式预览。");
        preview.showFormula(combined, formula.display(), valid -> {
            if (isShowing() && output.getChildren().contains(preview.view()) && current.getAsBoolean()) {
                apply.setDisable(!valid);
                status.setText(modeLabel + (valid ? "请核对渲染结果及公式含义。"
                        : "建议拼接后无法渲染，请重新补全。"));
            }
        });
    }

    private void adoptFormula(String insertion, boolean mock) {
        if (!current.getAsBoolean()) {
            documentChanged();
            return;
        }
        try {
            formula.adopter().insert(insertion, mock);
            close();
        } catch (IOException invalid) {
            status.setText(invalid.getMessage());
        }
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
        material.setEditable(!busy && (paper() || formula != null));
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
