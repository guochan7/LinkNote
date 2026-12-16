package linknote.ui;

import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.CheckBox;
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
    private final TextField input = new TextField();
    private final TextField summary = new TextField();
    private final TextField writing = new TextField();
    private final TextField paper = new TextField();
    private final TextField formula = new TextField();
    private final TextField before = new TextField();
    private final TextField after = new TextField();
    private final CheckBox nearby = new CheckBox("公式补全时发送当前小节标题和附近文字");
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

    private int number(TextField field) {
        try {
            return Integer.parseInt(field.getText().strip());
        } catch (NumberFormatException bad) {
            field.requestFocus();
            throw new IllegalArgumentException("请填写整数。");
        }
    }

    private boolean sameService() {
        return endpoint.getText().strip().equals(profile.config().endpoint());
    }

    private AIProfile.Config draft() {
        return new AIProfile.Config(endpoint.getText().strip(), model.getText().strip(),
                key.getText().strip(), seconds.getValue(),
                new AIProfile.Limits(number(input), number(summary), number(writing), number(paper),
                        number(formula), number(before), number(after), !nearby.isSelected() ? Boolean.FALSE
                                : sameService() && Boolean.TRUE.equals(profile.contextChoice()) ? Boolean.TRUE : null));
    }

    void show(javafx.stage.Window owner) {
        load(profile.config());
        var accept = new ButtonType("保存并使用", ButtonBar.ButtonData.OK_DONE);
        var dialog = new UiDialogs(owner).dialog("AI 设置", false, ButtonType.CANCEL, accept);
        var pane = dialog.getDialogPane();
        pane.setPrefWidth(590);
        var save = (Button) pane.lookupButton(accept);
        var fields = new GridPane(10, 5);
        var limits = profile.limits();
        nearby.setSelected(!Boolean.FALSE.equals(profile.contextChoice()));
        var values = List.of(limits.material(), limits.summary(), limits.writing(), limits.paper(),
                limits.formula(), limits.before(), limits.after());
        var captions = List.of("输入上限（字符）", "总结（tokens）", "整理（tokens）", "提取（tokens）",
                "补全（tokens）", "前文（字符）", "后文（字符）");
        var numbers = List.of(input, summary, writing, paper, formula, before, after);
        fields.add(new Label("接口地址"), 0, 0, 3, 1);
        fields.add(endpoint, 0, 1, 3, 1);
        fields.add(new Label("模型 ID"), 0, 2, 2, 1);
        fields.add(model, 0, 3, 2, 1);
        fields.add(new Label("超时（秒）"), 2, 2);
        fields.add(seconds, 2, 3);
        fields.add(new Label("API Key"), 0, 4, 3, 1);
        fields.add(key, 0, 5, 3, 1);
        for (int i = 0; i < numbers.size(); i++) {
            var field = numbers.get(i);
            field.setText(values.get(i).toString());
            field.setPrefColumnCount(7);
            GridPane.setHgrow(field, Priority.ALWAYS);
            int row = 6 + i / 3 * 2;
            fields.add(new Label(captions.get(i)), i % 3, row);
            fields.add(field, i % 3, row + 1);
        }
        fields.add(nearby, 0, 12, 3, 1);
        fields.add(new Label("保存后按 Alt+/ 将按以上范围发送到所填接口。"), 0, 13, 3, 1);
        var pick = new Button("导入 .env");
        var test = new Button("测试连接");
        var clear = new Button("清除已保存凭据");
        save.setId("ai-save");
        test.setId("ai-check");
        feedback.setWrapText(true);
        feedback.setText("当前来源 · " + profile.source() + "。更改接口地址后需重新填写密钥。");
        var actions = new javafx.scene.layout.FlowPane(8, 8, pick, test, clear);
        var form = new javafx.scene.layout.VBox(12, new Label("四项 AI 功能共用。保存到当前 Windows 用户的凭据管理器。"),
                fields, new Label("测试仅发送固定文本，真实接口可能计费。"), actions);
        feedback.setMinHeight(Label.USE_PREF_SIZE);
        UiDialogs.content(dialog, new javafx.scene.layout.VBox(8, form, feedback));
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
                save.setDisable(true);
                feedback.setText("正在测试连接…");
                client.complete("LinkNote connection test. Reply OK.", 128).whenComplete((answer, error) -> {
                    client.close();
                    javafx.application.Platform.runLater(() -> {
                        form.setDisable(false);
                        save.setDisable(false);
                        feedback.setText(error != null ? linknote.ai.AIService.errorMessage(error)
                                : answer.isBlank() ? "接口返回空内容。" : "连接成功。点击保存并使用。");
                    });
                });
            } catch (IllegalArgumentException ex) { feedback.setText(ex.getMessage()); }
        });
        save.addEventFilter(javafx.event.ActionEvent.ACTION, e -> {
            e.consume();
            try {
                var next = draft();
                try (var ignored = next.connect()) {
                    persist(dialog, next);
                }
            } catch (IllegalArgumentException failure) {
                feedback.setText(failure.getMessage());
            }
        });
        clear.setOnAction(e -> {
            if (new UiDialogs(pane.getScene().getWindow()).confirm("清除已保存凭据",
                    "移除本机保存的 AI 配置。已有环境变量仍会生效。", "清除")) persist(dialog, null);
        });
        dialog.showAndWait();
    }

    private void persist(javafx.scene.control.Dialog<ButtonType> dialog, AIProfile.Config next) {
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
