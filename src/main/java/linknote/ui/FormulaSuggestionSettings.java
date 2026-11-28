package linknote.ui;

import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.layout.VBox;
import javafx.stage.Window;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Optional;

record FormulaSuggestionSettings(boolean automatic, boolean nearby) {
    static FormulaSuggestionSettings read(Path file) {
        try {
            if (Files.isRegularFile(file) && Files.size(file) <= 128) {
                return switch (Files.readString(file).strip()) {
                    case "manual-nearby" -> new FormulaSuggestionSettings(false, true);
                    case "automatic-formula" -> new FormulaSuggestionSettings(true, false);
                    case "automatic-nearby" -> new FormulaSuggestionSettings(true, true);
                    default -> new FormulaSuggestionSettings(false, false);
                };
            }
        } catch (IOException unreadable) {
            // A missing or unreadable preference file keeps automatic requests off.
        }
        return new FormulaSuggestionSettings(false, false);
    }

    void write(Path file) throws IOException {
        Path path = file.toAbsolutePath().normalize();
        Files.createDirectories(path.getParent());
        Path temporary = Files.createTempFile(path.getParent(), ".formula-suggestions-", ".tmp");
        try {
            String trigger = automatic ? "automatic" : "manual";
            String scope = nearby ? "nearby" : "formula";
            Files.writeString(temporary, trigger + "-" + scope + "\n");
            Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    Optional<FormulaSuggestionSettings> edit(Window owner, String destination) {
        var save = new ButtonType("保存设置", ButtonBar.ButtonData.OK_DONE);
        var dialog = new Dialog<FormulaSuggestionSettings>();
        dialog.initOwner(owner);
        dialog.setTitle("就地公式补全设置");
        dialog.getDialogPane().getButtonTypes().addAll(save, ButtonType.CANCEL);
        var trigger = new CheckBox("在公式内停顿后自动请求建议");
        trigger.setId("formula-auto");
        trigger.setSelected(automatic);
        var context = new CheckBox("同时发送当前公式附近的文字");
        context.setId("formula-nearby");
        context.setSelected(nearby);
        var hint = new Label("调用目标 · " + destination
                + "\n本地定位公式。按 Alt+/ 请求建议，开启自动建议后也可在输入停顿时触发。");
        hint.setWrapText(true);
        dialog.getDialogPane().setContent(new VBox(9, hint, trigger, context));
        dialog.getDialogPane().setPrefWidth(430);
        dialog.setResultConverter(button -> button == save
                ? new FormulaSuggestionSettings(trigger.isSelected(), context.isSelected()) : null);
        return dialog.showAndWait();
    }
}
