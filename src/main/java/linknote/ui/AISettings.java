package linknote.ui;

import javafx.scene.control.Label;
import javafx.scene.control.Spinner;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Priority;
import linknote.ai.CompatibleAIClient;

import java.io.IOException;
import java.net.URI;
import java.util.List;

final class AISettings {
    private final TextField endpoint = new TextField();
    private final TextField model = new TextField();
    private final PasswordField key = new PasswordField();
    private final Spinner<Integer> seconds = new Spinner<>(5, 120, 30, 5);
    private final AIProfile profile;
    private final Label feedback = new Label();

    AISettings(AIProfile profile) {
        this.profile = profile;
        endpoint.setId("ai-endpoint");
        model.setId("ai-model");
        key.setId("ai-key");
        seconds.setId("ai-timeout");
        endpoint.setPromptText("https://…/v1/chat/completions");
        endpoint.textProperty().addListener((o, old, value) -> {
            if (!old.strip().equals(value.strip())) key.clear();
        });
    }

    private void load(AIProfile.Config config) {
        endpoint.setText(config.endpoint());
        model.setText(config.model());
        key.setText(config.key());
        seconds.getValueFactory().setValue(config.seconds());
    }

    private AIProfile.Config draft() {
        return new AIProfile.Config(endpoint.getText().strip(), model.getText().strip(),
                key.getText().strip(), seconds.getValue());
    }

    void show(javafx.stage.Window owner) {
        load(profile.config());
        var dialog = new javafx.scene.control.Dialog<Void>();
        dialog.initOwner(owner);
        dialog.setTitle("AI 设置");
        var pane = dialog.getDialogPane();
        pane.getButtonTypes().add(javafx.scene.control.ButtonType.CANCEL);
        pane.setPrefWidth(560);
        var fields = new GridPane(8, 10);
        fields.addRow(0, new Label("接口地址"), endpoint);
        fields.addRow(1, new Label("模型 ID"), model);
        fields.addRow(2, new Label("API Key"), key);
        fields.addRow(3, new Label("超时（秒）"), seconds);
        for (var field : List.of(endpoint, model, key)) GridPane.setHgrow(field, Priority.ALWAYS);
        var pick = new javafx.scene.control.Button("导入 .env");
        var test = new javafx.scene.control.Button("测试连接");
        var save = new javafx.scene.control.Button("保存并使用");
        var clear = new javafx.scene.control.Button("清除已保存凭据");
        save.setId("ai-save");
        test.setId("ai-check");
        feedback.setWrapText(true);
        feedback.setText("当前来源 · " + profile.source() + "。更改接口地址后需重新填写密钥。");
        var actions = new javafx.scene.layout.FlowPane(8, 8, pick, test, clear, save);
        var form = new javafx.scene.layout.VBox(12, new Label("四项 AI 功能共用。保存到当前 Windows 用户的凭据管理器。"),
                fields, new Label("测试仅发送固定文本，真实接口可能计费。"), actions);
        pane.setContent(new javafx.scene.layout.VBox(10, form, feedback));
        pick.setOnAction(e -> {
            var chooser = new javafx.stage.FileChooser();
            chooser.setTitle("选择包含 LINKNOTE_AI 配置的 .env 文件");
            var file = chooser.showOpenDialog(pane.getScene().getWindow());
            if (file == null) return;
            try {
                load(AIProfile.Config.read(file.toPath()));
                feedback.setText("已载入。请核对地址和模型后保存。");
            } catch (IOException invalid) {
                feedback.setText("导入失败，请检查 .env 中的接口地址、模型和密钥。");
            }
        });
        test.setOnAction(e -> {
            try {
                var client = draft().connect();
                form.setDisable(true);
                feedback.setText("正在测试连接…");
                client.complete("LinkNote connection test. Reply OK.", 128).whenComplete((answer, error) -> {
                    client.close();
                    javafx.application.Platform.runLater(() -> {
                        form.setDisable(false);
                        feedback.setText(error != null ? linknote.ai.AIService.errorMessage(error)
                                : answer.isBlank() ? "接口返回空内容。" : "连接成功。点击保存并使用。");
                    });
                });
            } catch (IllegalArgumentException ex) { feedback.setText(ex.getMessage()); }
        });
        save.setOnAction(e -> {
            var next = draft();
            try (var ignored = next.connect()) {
                persist(dialog, next);
            } catch (IllegalArgumentException ex) { feedback.setText(ex.getMessage()); }
        });
        clear.setOnAction(e -> {
            var confirm = new javafx.scene.control.Alert(javafx.scene.control.Alert.AlertType.CONFIRMATION,
                    "清除当前账户保存的 LinkNote 凭据？已有环境变量仍会生效。");
            confirm.initOwner(pane.getScene().getWindow());
            if (confirm.showAndWait().orElse(null) == javafx.scene.control.ButtonType.OK) persist(dialog, null);
        });
        dialog.showAndWait();
    }

    private void persist(javafx.scene.control.Dialog<Void> dialog, AIProfile.Config next) {
        var pane = dialog.getDialogPane();
        feedback.setText("正在更新 Windows 凭据…");
        pane.setDisable(true);
        dialog.setOnCloseRequest(e -> { if (pane.isDisabled()) e.consume(); });
        profile.persist(next).whenComplete((ignored, error) -> javafx.application.Platform.runLater(() -> {
            pane.setDisable(false);
            if (error != null) {
                feedback.setText("无法更新 Windows 凭据。请检查本机权限及配置长度。");
                return;
            }
            profile.activate(next);
            dialog.close();
        }));
    }

    int timeoutSeconds() {
        return profile.config().seconds();
    }

    CompatibleAIClient connect() { return profile.config().connect(); }

    String targetLabel() {
        var config = profile.config();
        if (config.key().isBlank()) return profile.source() + " · 请打开 AI 设置";
        try { return URI.create(config.endpoint()).getHost() + " · " + config.model(); }
        catch (IllegalArgumentException invalid) { return "请检查 AI 设置"; }
    }
}
