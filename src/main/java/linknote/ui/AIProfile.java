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
    record Limits(int material, int summary, int writing, int paper, int formula, int before, int after, Boolean nearby) {
        static final Limits DEFAULT = new Limits(linknote.ai.AITask.MATERIAL_LIMIT, 4096, 8192, 4096, 2048, 1000, 300, null);

        Limits {
            if (material < 1 || material > linknote.ai.AITask.MAX_INPUT || before < 0 || after < 0
                    || before > 10000 || after > 10000) {
                throw new IllegalArgumentException("输入范围 1–128000，前文和后文各 0–10000 字符。");
            }
            for (int count : new int[]{summary, writing, paper, formula}) {
                if (count < 1 || count > 65536) throw new IllegalArgumentException("输出范围 1–65536 tokens。");
            }
        }
    }

    record Config(String endpoint, String model, String key, int seconds, Limits limits) {
        Config {
            if (limits == null) limits = Limits.DEFAULT;
        }

        Config(String endpoint, String model, String key, int seconds) {
            this(endpoint, model, key, seconds, Limits.DEFAULT);
        }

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
    private Boolean contextChoice;
    private String source = "未配置";
    private Runnable changed = () -> {};

    public AIProfile() { this(new WindowsCredentials("LinkNote/AI/v1")); }

    public static AIProfile temporary() { return new AIProfile(null); }

    AIProfile(WindowsCredentials vault) {
        this.vault = vault;
        if (vault == null) return;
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

    Limits limits() { return config.limits(); }

    Boolean contextChoice() {
        if (contextChoice != null) return contextChoice;
        if (source.equals("环境变量")) {
            try {
                var prefs = java.util.prefs.Preferences.userNodeForPackage(AIProfile.class);
                if (config.endpoint().equals(prefs.get("contextEndpoint", null))) return prefs.getBoolean("nearby", false);
            } catch (SecurityException ignored) { return null; }
        }
        return limits().nearby();
    }

    void rememberContext(boolean choice) throws IOException {
        if (source.equals("Windows 凭据")) {
            var old = limits();
            var updated = new Limits(old.material(), old.summary(), old.writing(), old.paper(), old.formula(),
                    old.before(), old.after(), choice);
            var next = new Config(config.endpoint(), config.model(), config.key(), config.seconds(), updated);
            vault.call("save", JSON.writeValueAsBytes(next));
            config = next;
        } else if (source.equals("环境变量")) {
            try {
                var prefs = java.util.prefs.Preferences.userNodeForPackage(AIProfile.class);
                prefs.putBoolean("nearby", choice);
                prefs.put("contextEndpoint", config.endpoint());
                prefs.flush();
            } catch (Exception unavailable) { throw new IOException(unavailable); }
        }
        contextChoice = choice;
    }

    Config config() { return config; }
    String source() { return source; }
    void listen(Runnable listener) { changed = listener; }
    public void edit(javafx.stage.Window owner) { new AISettings(this).show(owner); }

    CompletableFuture<Void> persist(Config next) {
        return CompletableFuture.runAsync(() -> {
            try {
                if (vault == null) throw new IOException("没有本机凭据存储");
                vault.call(next == null ? "clear" : "save", next == null ? new byte[0] : JSON.writeValueAsBytes(next));
            } catch (IOException e) {
                throw new java.util.concurrent.CompletionException(e);
            }
        });
    }

    void activate(Config next) {
        contextChoice = null;
        if (next != null) {
            config = next;
            source = "Windows 凭据";
        } else {
            config = Config.from(System.getenv());
            source = config.key().isBlank() ? "未配置" : "环境变量";
        }
        changed.run();
    }
}
