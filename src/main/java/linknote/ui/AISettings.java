package linknote.ui;

import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;
import javafx.scene.control.TitledPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Priority;
import linknote.ai.CompatibleAIClient;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class AISettings extends TitledPane {
    private static final String ENDPOINT = "LINKNOTE_AI_ENDPOINT";
    private static final String MODEL = "LINKNOTE_AI_MODEL";
    private static final String KEY = "LINKNOTE_AI_KEY";
    private final TextField endpoint = new TextField();
    private final TextField model = new TextField();
    private final PasswordField key = new PasswordField();

    AISettings(boolean mock) {
        super();
        setText("连接设置");
        setExpanded(false);
        setAnimated(false);
        var fileValues = mock ? Map.<String, String>of() : readEnvironmentFile();
        endpoint.setText(value(fileValues, ENDPOINT));
        model.setText(value(fileValues, MODEL));
        key.setText(value(fileValues, KEY));
        endpoint.setPromptText("HTTPS /chat/completions 地址");
        key.setPromptText("本机 API Key");
        var fields = new GridPane(8, 6);
        fields.addRow(0, new Label("接口地址"), endpoint);
        fields.addRow(1, new Label("模型 ID"), model);
        fields.addRow(2, new Label("API Key"), key);
        for (TextField input : List.of(endpoint, model, key)) {
            GridPane.setHgrow(input, Priority.ALWAYS);
        }
        setContent(fields);
    }

    boolean hasKey() {
        return !key.getText().isBlank();
    }

    CompatibleAIClient connect() {
        if (!hasKey()) {
            throw new IllegalArgumentException("请在连接设置中填写 API Key，或使用 Mock。");
        }
        try {
            return new CompatibleAIClient(URI.create(endpoint.getText().strip()), key.getText().strip(),
                    model.getText().strip());
        } catch (IllegalArgumentException invalid) {
            throw new IllegalArgumentException("请检查接口地址、模型 ID 和 API Key 的格式。");
        }
    }

    String targetLabel() {
        String modelId = model.getText().strip();
        try {
            String host = URI.create(endpoint.getText().strip()).getHost();
            return host == null ? modelId : host + " · " + modelId;
        } catch (IllegalArgumentException invalid) {
            return modelId;
        }
    }

    void onChange(Runnable action) {
        endpoint.textProperty().addListener((obs, before, after) -> action.run());
        model.textProperty().addListener((obs, before, after) -> action.run());
        key.textProperty().addListener((obs, before, after) -> action.run());
    }

    private static String value(Map<String, String> file, String name) {
        String configured = System.getenv(name);
        return configured == null || configured.isBlank() ? file.getOrDefault(name, "") : configured;
    }

    private static Map<String, String> readEnvironmentFile() {
        Path file = Path.of(".env");
        if (!Files.isRegularFile(file)) {
            return Map.of();
        }
        try (var input = Files.newInputStream(file)) {
            byte[] bytes = input.readNBytes(32_769);
            if (bytes.length > 32_768) {
                return Map.of();
            }
            Map<String, String> values = new HashMap<>();
            for (String line : new String(bytes, StandardCharsets.UTF_8).lines().toList()) {
                int separator = line.indexOf('=');
                if (separator < 0) {
                    continue;
                }
                String name = line.substring(0, separator).strip();
                if (ENDPOINT.equals(name) || MODEL.equals(name) || KEY.equals(name)) {
                    String value = line.substring(separator + 1).strip();
                    if (value.length() >= 2 && ((value.startsWith("\"") && value.endsWith("\""))
                            || (value.startsWith("'") && value.endsWith("'")))) {
                        value = value.substring(1, value.length() - 1);
                    }
                    values.put(name, value);
                }
            }
            return values;
        } catch (IOException unavailable) {
            return Map.of();
        }
    }
}
