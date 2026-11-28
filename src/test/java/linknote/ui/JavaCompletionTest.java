package linknote.ui;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class JavaCompletionTest {
    @Test
    void replacesOnlyThePrefixAndUsesDeclarationsFromTheCurrentFence() {
        var candidates = atCursor("""
                备注
                ~~~java
                int result = 1;
                // int renamed = 2;
                String example = "int returned = 3;";
                int[] retries = {};
                re| + later();
                int recent;
                ~~~
                """);
        assertTrue(candidates.stream().anyMatch(item -> item.label().equals("result")));
        assertTrue(candidates.stream().anyMatch(item -> item.label().equals("retries")));
        assertTrue(candidates.stream().noneMatch(item -> List.of("renamed", "recent", "returned").contains(item.label())));
        assertEquals(JavaCompletion.Kind.KEYWORD, candidates.stream().filter(item -> item.label().equals("return"))
                .findFirst().orElseThrow().kind());

        String source = "~~~java\nsout| + later()\n~~~";
        var candidate = atCursor(source).getFirst();
        String markdown = source.replace("|", "");
        assertEquals(JavaCompletion.Kind.TEMPLATE, candidate.kind());
        assertEquals("~~~java\nSystem.out.println(); + later()\n~~~",
                markdown.substring(0, candidate.start()) + candidate.insertion() + markdown.substring(candidate.end()));
    }

    @Test
    void respectsMarkdownFenceLanguageAndJavaCommentsAndLiterals() {
        assertTrue(atCursor("ret| in prose\n~~~java\nreturn;\n~~~").isEmpty());
        assertTrue(atCursor("~~~python\nret|\n~~~").isEmpty());
        assertTrue(atCursor("~~~java\n// ret|\n~~~").isEmpty());
        assertTrue(atCursor("~~~java\nString x = \"ret|\";\n~~~").isEmpty());
        assertTrue(atCursor("~~~java\nint remembered;\n~~~\n\n~~~java\nrem|\n~~~").isEmpty());
        assertEquals("return", atCursor("~~~JAVA\nret|").getFirst().insertion());
    }

    private static List<JavaCompletion.Candidate> atCursor(String marked) {
        int caret = marked.indexOf('|');
        return JavaCompletion.suggest(marked.substring(0, caret) + marked.substring(caret + 1), caret);
    }
}
