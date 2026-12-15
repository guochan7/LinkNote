package linknote.ui;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CodeCompletionTest {
    @Test
    void providesBasicTypesAndLibraryNamesForEachSupportedLanguage() {
        assertTrue(labels("~~~c\ndou|\n~~~").contains("double"));
        assertTrue(labels("~~~c\nstrl|\n~~~").contains("strlen"));
        assertEquals(List.of("std::cout"), labels("~~~c++\nstd::co|\n~~~"));
        assertEquals(List.of("Math.max"), labels("~~~JAVA\nMath.ma|\n~~~"));
        assertEquals(List.of("print"), labels("~~~python\npri|\n~~~"));
        assertEquals(List.of("console.log"), labels("~~~js\nconsole.lo|\n~~~"));
        assertTrue(labels("~~~javascript\nle|\n~~~").contains("let"));
        assertTrue(labels("~~~py\nflo|\n~~~").contains("float"));
        assertTrue(labels("~~~python\nstd::co|\n~~~").isEmpty());
        assertTrue(labels("~~~java\nsout|\n~~~").contains("sout · 标准输出"));
        assertTrue(labels("~~~java\nret|\n~~~").contains("return"));
        assertTrue(labels("~~~java\n// sout|\n~~~").isEmpty());
        assertTrue(labels("~~~py\nsout|\n~~~").isEmpty());
        var loop = new CodeCompletion(CompletionWords::defaultWords).suggest("~~~java\n  fori", 14).getFirst();
        assertEquals("for (int i = 0; i < n; i++) {\n      \n  }", loop.insertion());
    }

    @Test
    void usesRealSourceOffsetsAndKeepsTheTextAfterTheCaret() {
        String marked = "说明\n\n~~~cpp\nstd::co| << total_count;\n~~~\n";
        int caret = marked.indexOf('|');
        String markdown = marked.replace("|", "");
        var candidate = new CodeCompletion(CompletionWords::defaultWords).suggest(markdown, caret).getFirst();
        assertEquals("std::co", markdown.substring(candidate.start(), candidate.end()));
        assertEquals(marked.replace("std::co|", "std::cout"),
                markdown.substring(0, candidate.start()) + candidate.label() + markdown.substring(candidate.end()));
        assertEquals(List.of("console.log"), labels("~~~js\nconsole.|(\"existing argument\");\n~~~"));
    }

    @Test
    void usesNamesFromThisBlockBeforeTheCaretAndSkipsNonCodeText() {
        var names = labels("""
                ~~~
                total_count = 1
                total_count = 2
                // total_comment = 3
                # total_hash = 4
                string = "total_quoted"
                tot|
                total_after = 1
                ~~~
                """);
        assertEquals(List.of("total_count"), names);
        assertEquals(List.of("result"), labels("~~~ruby\nresult = 1\nres|\n~~~"));
        assertTrue(labels("~~~java\nint remembered;\n~~~\n\n~~~java\nrem|\n~~~").isEmpty());
        assertTrue(labels("~~~java\n/* ret| */\n~~~").isEmpty());
        assertTrue(labels("~~~python\n# pri|\n~~~").isEmpty());
        assertTrue(labels("~~~python\n'''docstring\npri|\n'''\n~~~").isEmpty());
        assertTrue(labels("~~~java\n\"Math.ma|\"\n~~~").isEmpty());
    }

    @Test
    void keepsCompletionInsideFencesIncludingUnclosedDrafts() {
        assertTrue(labels("pri| in prose\n~~~python\nprint('x')\n~~~").isEmpty());
        assertTrue(labels("\u0060pri|\u0060 in prose").isEmpty());
        assertTrue(labels("    pri| indented Markdown code").isEmpty());
        assertTrue(labels("~~~py|thon\nprint('x')\n~~~").isEmpty());
        assertTrue(labels("~~~python\n    print('x')\n  |~~~").isEmpty());
        assertEquals(List.of("print"), labels("~~~py\n\npri|"));
        assertEquals(List.of("print"), labels("> ~~~py\n> pri|\n> ~~~"));
        assertTrue(labels("> ~~~py\n> print('x')\n\npri|").isEmpty());
        String draft = "~~~py\n";
        assertNotNull(new CodeCompletion(CompletionWords::defaultWords).blockAt(draft, draft.length()));
    }

    private static List<String> labels(String marked) {
        int caret = marked.indexOf('|');
        String markdown = marked.substring(0, caret) + marked.substring(caret + 1);
        return new CodeCompletion(CompletionWords::defaultWords).suggest(markdown, caret)
                .stream().map(CodeCompletion.Candidate::label).toList();
    }
}
