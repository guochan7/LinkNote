package linknote.ui;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class WindowsCredentialsTest {
    @Test void importsWholeProfile(@TempDir Path temp) throws Exception {
        Path file = temp.resolve(".env");
        Files.writeString(file, "\ufeffLINKNOTE_AI_MODEL='模型'\nLINKNOTE_AI_KEY=\"sample=key\"\n");
        assertThrows(java.io.IOException.class, () -> AIProfile.Config.read(file));
        Files.writeString(file, "LINKNOTE_AI_ENDPOINT=https://example.invalid/chat/completions\n", StandardOpenOption.APPEND);
        var config = AIProfile.Config.read(file);
        assertEquals("模型", config.model());
        assertEquals("sample=key", config.key());
        assertFalse(config.toString().contains("sample"));
    }

    @Test @EnabledOnOs(OS.WINDOWS)
    void roundTrip() throws Exception {
        String name = "LinkNote/Test/" + UUID.randomUUID();
        var vault = new WindowsCredentials(name);
        var empty = new byte[0];
        var sample = "test-only-配置".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        assertArrayEquals(empty, vault.call("load", empty));
        try {
            var settings = new AIProfile(false, vault);
            var expected = new AIProfile.Config("https://example.invalid/v1/chat/completions", "模型", "test-only", 55);
            settings.persist(expected).get(10, java.util.concurrent.TimeUnit.SECONDS);
            for (int i = 0; i < 5; i++) {
                var restored = new AIProfile(false, new WindowsCredentials(name));
                assertEquals(expected, restored.config());
                assertFalse(restored.debug());
                for (int action = 0; action < 4; action++) {
                    try (var ignored = restored.config().connect()) {
                        assertEquals(55, restored.config().seconds());
                    }
                }
            }
            vault.call("save", sample);
            assertArrayEquals(sample, new WindowsCredentials(name).call("load", empty));
        } finally {
            vault.call("clear", empty);
        }
        assertArrayEquals(empty, vault.call("load", empty));
    }
}
