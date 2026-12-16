package linknote.ui;

import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.layout.VBox;
import javafx.stage.Screen;
import javafx.stage.Window;

import java.util.List;
import java.util.Optional;
import java.util.function.Function;

public final class UiDialogs {
    private final Window owner;

    public UiDialogs(Window owner) {
        this.owner = owner;
    }

    Dialog<ButtonType> dialog(String heading, boolean caution, ButtonType... buttons) {
        var dialog = new Dialog<ButtonType>();
        dialog.initOwner(owner);
        dialog.setTitle("LinkNote");
        dialog.setHeaderText(heading);
        dialog.setResizable(true);
        var pane = dialog.getDialogPane();
        pane.getStylesheets().add(UiDialogs.class.getResource("/linknote.css").toExternalForm());
        pane.setPrefWidth(480);
        pane.getButtonTypes().setAll(buttons);
        dialog.setOnShown(event -> {
            var bar = (ButtonBar) pane.lookup(".button-bar");
            if (bar != null) bar.setButtonOrder(ButtonBar.BUTTON_ORDER_NONE);
            for (var type : buttons) {
                var button = (Button) pane.lookupButton(type);
                boolean cancel = type.getButtonData().isCancelButton();
                button.setDefaultButton(caution ? cancel : type == buttons[buttons.length - 1] && !cancel);
                if (caution && cancel) button.requestFocus();
                if (!cancel && type == buttons[buttons.length - 1]) {
                    button.getStyleClass().add(caution ? "danger" : "primary");
                }
            }
        });
        return dialog;
    }

    static void content(Dialog<ButtonType> dialog, Node node) {
        var scroll = new ScrollPane(node);
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        scroll.setMaxHeight(Screen.getPrimary().getVisualBounds().getHeight() * .62);
        scroll.setStyle("-fx-background-color:white; -fx-background:white;");
        dialog.getDialogPane().setContent(scroll);
    }

    private static Label label(String text) {
        var label = new Label(text);
        label.setWrapText(true);
        label.setMinHeight(Label.USE_PREF_SIZE);
        return label;
    }

    public ButtonType choose(String heading, String details, ButtonType cancel, ButtonType first, ButtonType second) {
        var prompt = dialog(heading, true, cancel, first, second);
        content(prompt, label(details));
        return prompt.showAndWait().orElse(cancel);
    }

    public boolean confirm(String heading, Node details, String verb, boolean caution) {
        var yes = new ButtonType(verb, ButtonBar.ButtonData.OK_DONE);
        var prompt = dialog(heading, caution, ButtonType.CANCEL, yes);
        content(prompt, details);
        return prompt.showAndWait().orElse(ButtonType.CANCEL) == yes;
    }

    public boolean confirm(String heading, String details, String verb) {
        return confirm(heading, label(details), verb, true);
    }

    public void message(String heading, String details) {
        var prompt = dialog(heading, false, ButtonType.OK);
        content(prompt, label(details));
        prompt.showAndWait();
    }

    public <T> Optional<T> restore(List<T> entries) {
        var choices = new ComboBox<T>();
        choices.getItems().setAll(entries);
        choices.getSelectionModel().selectFirst();
        choices.setMaxWidth(Double.MAX_VALUE);
        return confirm("选择要恢复到原位置的笔记", choices, "恢复", false)
                ? Optional.ofNullable(choices.getValue()) : Optional.empty();
    }

    public Optional<String> input(String title, String caption, Function<String, String> validate) {
        var field = new TextField();
        return form(title, "新建", field, caption, validate, null, null) ? Optional.of(field.getText()) : Optional.empty();
    }

    public boolean form(String title, String verb, TextField first, String caption, Function<String, String> validate,
                        TextField filename, Function<String, String> checkFile) {
        var accept = new ButtonType(verb, ButtonBar.ButtonData.OK_DONE);
        var dialog = dialog(title, false, ButtonType.CANCEL, accept);
        var button = (Button) dialog.getDialogPane().lookupButton(accept);
        var fields = new VBox(7);
        field(fields, button, first, caption, validate);
        if (filename != null) field(fields, button, filename, "文件名（不含 .md）", checkFile);
        content(dialog, fields);
        dialog.setOnShowing(e -> Platform.runLater(first::requestFocus));
        return dialog.showAndWait().orElse(ButtonType.CANCEL) == accept;
    }

    private static void field(VBox fields, Button button, TextField field, String caption, Function<String, String> check) {
        var error = label("");
        error.getStyleClass().add("field-error");
        error.setMinHeight(22);
        fields.getChildren().addAll(label(caption), field, error);
        Runnable validate = () -> {
            error.setText(field.getText().isBlank() ? "" : check.apply(field.getText()));
            button.setDisable(fields.getChildren().stream().anyMatch(child ->
                    child instanceof TextField input && input.getText().isBlank()
                    || child instanceof Label feedback && feedback.getStyleClass().contains("field-error")
                    && !feedback.getText().isEmpty()));
        };
        field.textProperty().addListener(o -> validate.run());
        validate.run();
    }
}
