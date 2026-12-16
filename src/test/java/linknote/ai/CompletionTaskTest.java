package linknote.ai;

import com.fasterxml.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CompletionTaskTest {
    @Test
    void acceptsOnlyShortCluesForMissingInformation() {
        var task = new CompletionTask("E =", "", false);
        assertTrue(task.parse("{\"status\":\"no_suggestion\",\"formula\":\"\",\"hint\":\"请说明 E 的含义\"}").hint().contains("E"));
        assertFalse(task.parse("{\"status\":\"ok\",\"formula\":\"mc^2\"}").hasSuggestion());
        assertEquals("定义变量", task.parse("{\"status\":\"no_suggestion\",\"formula\":\"\",\"hint\":\"定义变量\"}").hint());
        assertThrows(IllegalStateException.class, () -> task.parse("{\"status\":\"ok\",\"formula\":\"x\",\"hint\":\"a\"}"));
    }

    @Test
    void packagesOnlyTheWholeFormulaAndConfirmedContext() throws Exception {
        var task = new CompletionTask("\\frac{a}{b}", "分子为 a 的平方", false);
        var material = new JsonMapper().readTree(task.prompt());
        assertFalse(task.parse("{\"status\":\"ok\",\"formula\":\"a= \"}").hasSuggestion());
        assertEquals(2, material.size());
        assertEquals("\\frac{a}{b}", material.get("formula").textValue());
        assertEquals("分子为 a 的平方", material.get("context").textValue());
        assertTrue(task.instructions().contains("完整数学表达式"));
        assertThrows(IllegalArgumentException.class, () -> new CompletionTask("a=b", "x".repeat(AITask.MAX_INPUT - 2), false));
    }

    @Test
    void validatesTheWholeFormulaResponseAndKeepsEscapedLatex() {
        var task = new CompletionTask("a=", "", false);
        assertEquals("\\frac{1}{2}", task.parse("{\"status\":\"ok\",\"formula\":\"\\\\frac{1}{2}\"}").formula());
        assertEquals("\\$", task.parse("{\"status\":\"ok\",\"formula\":\"\\\\$\"}").formula());
        assertFalse(task.parse("{\"status\":\"no_suggestion\",\"formula\":\"\"}").hasSuggestion());
        for (String invalid : List.of(
                "{\"status\":\"ok\",\"formula\":\"   \"}",
                "{\"status\":\"ok\",\"formula\":\"$x$\"}",
                "{\"status\":\"ok\",\"formula\":\"x\\ny\"}",
                "{\"status\":\"no_suggestion\",\"formula\":\"x\"}",
                "{\"status\":\"ok\",\"formula\":\"x\",\"target\":\"another note\"}",
                "{\"status\":\"ok\",\"formula\":\"" + "x".repeat(1601) + "\"}",
                "not JSON")) {
            assertThrows(IllegalStateException.class, () -> task.parse(invalid));
        }
        assertEquals("x\ny", new CompletionTask("a=", "", true)
                .parse("{\"status\":\"ok\",\"formula\":\"x\\ny\"}").formula());
    }
}
