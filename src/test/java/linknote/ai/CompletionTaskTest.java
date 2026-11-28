package linknote.ai;

import com.fasterxml.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CompletionTaskTest {
    @Test
    void packagesOnlyTheFormulaFragmentsAndConfirmedContext() throws Exception {
        var task = new CompletionTask("\\frac{a", "}{b}", "分子为 a 的平方", false);
        var material = new JsonMapper().readTree(task.prompt());
        assertEquals(3, material.size());
        assertEquals("\\frac{a", material.get("left").textValue());
        assertEquals("}{b}", material.get("right").textValue());
        assertEquals("分子为 a 的平方", material.get("context").textValue());
        assertTrue(task.instructions().contains("原有源码和定界符由编辑器保留"));
        assertThrows(IllegalArgumentException.class, () -> new CompletionTask("a", "=b", "x".repeat(1198), false));
    }

    @Test
    void validatesTheInsertOnlyResponseAndKeepsEscapedLatex() {
        var task = new CompletionTask("a=", "", "", false);
        assertEquals("\\frac{1}{2}", task.parse("{\"status\":\"ok\",\"insert\":\"\\\\frac{1}{2}\"}").insertion());
        assertEquals("\\$", task.parse("{\"status\":\"ok\",\"insert\":\"\\\\$\"}").insertion());
        assertFalse(task.parse("{\"status\":\"no_suggestion\",\"insert\":\"\"}").hasSuggestion());
        for (String invalid : List.of(
                "{\"status\":\"ok\",\"insert\":\"   \"}",
                "{\"status\":\"ok\",\"insert\":\"$x$\"}",
                "{\"status\":\"ok\",\"insert\":\"x\\ny\"}",
                "{\"status\":\"no_suggestion\",\"insert\":\"x\"}",
                "{\"status\":\"ok\",\"insert\":\"x\",\"target\":\"another note\"}",
                "{\"status\":\"ok\",\"insert\":\"" + "x".repeat(513) + "\"}",
                "not JSON")) {
            assertThrows(IllegalStateException.class, () -> task.parse(invalid));
        }
        assertEquals("x\ny", new CompletionTask("a=", "", "", true)
                .parse("{\"status\":\"ok\",\"insert\":\"x\\ny\"}").insertion());
    }
}
