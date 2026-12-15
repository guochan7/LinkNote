package linknote.ui;

import com.fasterxml.jackson.databind.json.JsonMapper;
import linknote.ai.CompatibleAIClient;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

public final class AIProfile {
    record Config(String endpoint, String model, String key, int seconds) {
        @Override public String toString() { return "AI configuration"; }

        CompatibleAIClient connect() {
            if (key.isBlank()) throw new IllegalArgumentException("请打开 AI 设置，导入 .env 或填写连接信息。");
            try {
                return new CompatibleAIClient(URI.create(endpoint), key, model, seconds);
            } catch (IllegalArgumentException invalid) {
                throw new IllegalArgumentException("请检查模型、密钥和以 /chat/completions 结尾的 HTTPS 地址。");
            }
        }

        static Config from(Map<String, String> values) {
            return new Config(values.getOrDefault("LINKNOTE_AI_ENDPOINT", "").strip(),
                    values.getOrDefault("LINKNOTE_AI_MODEL", "").strip(),
                    values.getOrDefault("LINKNOTE_AI_KEY", "").strip(), 30);
        }

        static Config read(Path file) throws IOException {
            var values = new HashMap<String, String>();
            try (var in = Files.newInputStream(file)) {
                var data = in.readNBytes(32769);
                if (data.length > 32768) throw new IOException();
                for (String line : new String(data, StandardCharsets.UTF_8).replace("\ufeff", "").lines().toList()) {
                    int split = line.indexOf('=');
                    if (split <= 0) continue;
                    String value = line.substring(split + 1).strip();
                    if (value.length() >= 2 && (value.startsWith("\"") && value.endsWith("\"")
                            || value.startsWith("'") && value.endsWith("'"))) value = value.substring(1, value.length()-1);
                    values.put(line.substring(0, split).strip(), value);
                }
            }
            Config config = from(values);
            try (var client = config.connect()) { return config; }
            catch (IllegalArgumentException bad) { throw new IOException(); }
        }
    }

    private static final JsonMapper JSON = new JsonMapper();
    private final WindowsCredentials vault;
    private Config config = Config.from(Map.of());
    private String source = "未配置";
    private boolean debug;
    private Runnable changed = () -> {};

    public AIProfile(boolean mock) {
        this(mock, new WindowsCredentials("LinkNote/AI/v1"));
    }

    AIProfile(boolean mock, WindowsCredentials vault) {
        this.vault = vault;
        debug = mock;
        if (mock) return;
        var env = Config.from(System.getenv());
        if (!env.key().isEmpty() && !env.model().isEmpty() && !env.endpoint().isEmpty()) {
            config = env;
            source = "环境变量";
        }
        try {
            byte[] bytes = vault.call("load", new byte[0]);
            if (bytes.length > 0) {
                var saved = JSON.readValue(bytes, Config.class);
                try (var check = saved.connect()) {
                    config = saved;
                    source = "Windows 凭据";
                }
            }
        } catch (IOException | RuntimeException failure) {
            if (config.key().isBlank()) source = "无法读取 Windows 凭据";
        }
    }

    Config config() { return config; }
    boolean debug() { return debug; }
    String source() { return source; }
    void listen(Runnable listener) { changed = listener; }
    public void edit(javafx.stage.Window owner) { new AISettings(this).show(owner); }

    CompletableFuture<Void> persist(Config next) {
        return CompletableFuture.runAsync(() -> {
            try {
                vault.call(next == null ? "clear" : "save", next == null ? new byte[0] : JSON.writeValueAsBytes(next));
            } catch (IOException e) {
                throw new java.util.concurrent.CompletionException(e);
            }
        });
    }

    void activate(Config next, boolean mock) {
        if (next != null) {
            config = next;
            source = "Windows 凭据";
        } else if (!mock) {
            config = Config.from(System.getenv());
            source = config.key().isBlank() ? "未配置" : "环境变量";
        }
        debug = mock;
        changed.run();
    }
}
