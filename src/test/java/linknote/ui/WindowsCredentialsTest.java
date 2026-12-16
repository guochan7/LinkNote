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
            var settings = new AIProfile(vault);
            var expected = new AIProfile.Config("https://example.invalid/v1/chat/completions", "模型", "test-only", 55);
            vault.call("save", """
                    {"endpoint":"https://example.invalid/v1/chat/completions","model":"模型","key":"test-only","seconds":55}
                    """.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            assertEquals(expected, new AIProfile(vault).config());
            settings.persist(expected).get(10, java.util.concurrent.TimeUnit.SECONDS);
            for (int i = 0; i < 5; i++) {
                var restored = new AIProfile(new WindowsCredentials(name));
                assertEquals(expected, restored.config());

                for (int action = 0; action < 4; action++) {
                    try (var ignored = restored.config().connect()) {
                        assertEquals(55, restored.config().seconds());
                    }
                }
            }
            assertNull(new AIProfile(vault).contextChoice());
            var limits = new AIProfile.Limits(40000, 4321, 9000, 2048, 1234, 800, 200, true);
            var custom = new AIProfile.Config(expected.endpoint(), expected.model(), expected.key(), 40, limits);
            settings.persist(custom).join();
            var reloaded = new AIProfile(vault);
            assertEquals(custom, reloaded.config());
            reloaded.rememberContext(false);
            assertFalse(new AIProfile(vault).contextChoice());
            assertEquals(4321, new AIProfile(vault).limits().summary());
            assertThrows(IllegalArgumentException.class,
                    () -> new AIProfile.Limits(0, 4321, 9000, 2048, 1234, 800, 200, true));
            vault.call("save", sample);
            assertArrayEquals(sample, new WindowsCredentials(name).call("load", empty));
        } finally {
            vault.call("clear", empty);
        }
        assertArrayEquals(empty, vault.call("load", empty));
    }
}
