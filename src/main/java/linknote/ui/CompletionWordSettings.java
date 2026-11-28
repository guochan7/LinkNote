package linknote.ui;

import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Modality;
import javafx.stage.Window;
import linknote.ui.CodeCompletion.Language;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;

final class CompletionWordSettings extends Dialog<Void> {
    private final CompletionWords words;
    private final ComboBox<Language> languages = new ComboBox<>();
    private final ListView<String> entries = new ListView<>();
    private final TextField name = new TextField();
    private final Label status = new Label();

    CompletionWordSettings(Window owner, CompletionWords words) {
        this.words = words;
        initOwner(owner);
        initModality(Modality.WINDOW_MODAL);
        setTitle("自定义代码补全");
        getDialogPane().getStylesheets().addAll(owner.getScene().getStylesheets());
        getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
        getDialogPane().setPrefWidth(560);
        setResizable(true);

        languages.setId("completion-languages");
        languages.getItems().setAll(Arrays.stream(Language.values()).filter(language -> language != Language.OTHER).toList());
        languages.getSelectionModel().selectFirst();
        languages.setAccessibleText("词表语言");
        entries.setId("completion-words");
        entries.setPrefHeight(230);
        entries.setAccessibleText("已有补全名称");
        name.setId("completion-word");
        name.setPromptText("输入完整名称，例如 np.linspace");
        name.setAccessibleText("补全名称");
        status.setId("completion-status");
        status.setWrapText(true);

        var add = action("添加", "completion-add", () -> update(false));
        var edit = action("修改", "completion-edit", () -> update(true));
        var delete = action("删除", "completion-delete", this::delete);
        var importWords = action("从 JSON 导入", "completion-import", this::chooseImport);
        boolean unavailable = words.loadProblem() != null;
        add.setDisable(unavailable);
        importWords.setDisable(unavailable);
        edit.disableProperty().bind(entries.getSelectionModel().selectedItemProperty().isNull());
        delete.disableProperty().bind(edit.disableProperty());
        entries.setDisable(unavailable);
        name.setDisable(unavailable);

        entries.getSelectionModel().selectedItemProperty().addListener((observable, before, after) ->
                name.setText(after == null ? "" : after));
        languages.valueProperty().addListener((observable, before, after) -> display());
        HBox.setHgrow(name, Priority.ALWAYS);
        var content = new VBox(9, new HBox(9, new Label("语言"), languages, importWords),
                entries, new HBox(8, name, add, edit, delete), status);
        VBox.setVgrow(entries, Priority.ALWAYS);
        getDialogPane().setContent(content);
        display();
    }

    private static Button action(String text, String id, Runnable action) {
        var button = new Button(text);
        button.setId(id);
        button.setOnAction(event -> action.run());
        return button;
    }

    private void display() {
        entries.getItems().setAll(words.words(languages.getValue()));
        entries.getSelectionModel().clearSelection();
        name.clear();
        if (words.loadProblem() == null) {
            status.setText(entries.getItems().size() + " 个候选");
        } else {
            status.setText("无法打开用户词表，请修正文件后重新打开设置。\n" + words.path() + "\n" + words.loadProblem());
        }
    }

    private void update(boolean edit) {
        String value = name.getText().strip();
        if (!CodeCompletion.validWord(value)) {
            status.setText("请输入完整的名称，例如 print、Math.max 或 std::cout。");
            return;
        }
        var next = new ArrayList<>(words.words(languages.getValue()));
        int index = edit ? entries.getSelectionModel().getSelectedIndex() : next.size();
        int existing = next.indexOf(value);
        if (existing >= 0 && existing != index) {
            status.setText("该语言的词表已有这个名称。");
            return;
        }
        if (edit) {
            next.set(index, value);
        } else {
            next.add(value);
        }
        save(next, edit ? "已修改候选。" : "已添加候选。");
    }

    private void delete() {
        var next = new ArrayList<>(words.words(languages.getValue()));
        next.remove(entries.getSelectionModel().getSelectedIndex());
        save(next, "已删除候选。");
    }

    private void save(ArrayList<String> next, String message) {
        try {
            words.update(languages.getValue(), next);
            display();
            status.setText(message);
        } catch (IOException problem) {
            status.setText("无法保存词表。 " + problem.getMessage());
        }
    }

    private void chooseImport() {
        var chooser = new FileChooser();
        chooser.setTitle("导入代码补全词表");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("JSON 词表", "*.json"));
        var selected = chooser.showOpenDialog(window());
        if (selected != null) {
            previewImport(selected.toPath());
        }
    }

    private void previewImport(Path file) {
        try {
            var plan = words.previewImport(file);
            var confirm = new ButtonType("合并到词表", ButtonBar.ButtonData.OK_DONE);
            var preview = new Alert(Alert.AlertType.CONFIRMATION, "", confirm, ButtonType.CANCEL);
            preview.initOwner(window());
            preview.setTitle("导入词表");
            preview.setHeaderText(file.getFileName().toString());
            var counts = new Label("新增 " + plan.additions() + " 项 · 重复 " + plan.duplicates()
                    + " 项 · 错误 " + plan.errors().size() + " 项");
            var content = new VBox(8, counts);
            if (!plan.errors().isEmpty()) {
                var details = new TextArea(String.join("\n", plan.errors()));
                details.setEditable(false);
                details.setWrapText(true);
                details.setPrefRowCount(5);
                content.getChildren().add(details);
            }
            preview.getDialogPane().setContent(content);
            preview.getDialogPane().lookupButton(confirm).setDisable(plan.additions() == 0);
            if (preview.showAndWait().orElse(ButtonType.CANCEL) == confirm) {
                words.applyImport(plan);
                display();
                status.setText("已导入 " + plan.additions() + " 个候选。");
            }
        } catch (IOException problem) {
            status.setText("无法导入词表。 " + problem.getMessage());
        }
    }

    private Window window() {
        return getDialogPane().getScene().getWindow();
    }
}
