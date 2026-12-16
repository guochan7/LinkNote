package linknote.ui;

import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class SmartPasteTest {
    @Test void protectsMarkdownAndProse() {
        for (String text : List.of("普通文字和 std::cout", "`int n;`", "std::cout", "System.out.println",
                "The result is ready.", "Use std::cout << x; to print x.", "This is a sentence;", "$x = f(y)$", "## 题解\nint n;", "```cpp\nint n;\n```",
                "算法如下\nint x;", "标题 | 值\n---|---\nA | B", "$$\\Sigma=$$", "请看这个例子\n\n```java\nint n;\n```")) {
            assertNull(EditorActions.language(text, null), text);
        }
        var md = new MarkdownPreview();
        for (String text : List.of("$$\nx=|\n$$", "$x=|y$", "`value|`", "[$|](a)", "$$\\Sigma=|", "$x=|")) {
            int caret = text.indexOf('|');
            assertTrue(md.insideMarkup(text.replace("|", ""), caret, caret), text);
        }
        assertFalse(md.insideMarkup("$x$ 文字", 6, 6));
    }

    @Test void detectsRawSourceWithoutLosingWhitespace() {
        String rod = "#include <vector>\nusing namespace std;\n\nint main() {\n\treturn 0; // 价格 ```\n}\n";
        assertEquals("cpp", EditorActions.language(rod, null));
        assertEquals("````cpp\n" + rod + "````", EditorActions.fenced(rod, "cpp"));
        for (String text : List.of("(displayln <val>)", "import tensorflow as tf", "int a = 1;", "i++;", "addiu $t0, $zero, 1", "for (int i=0;i<n;++i) {",
                "std::cout << a;", "x[i] = y;", "printf(\"值\");", "System.out.println(42);",
                "def square(n):\n    return n*n", "console.log(x);")) {
            assertNotNull(EditorActions.language(text, null), text);
        }
        assertEquals("", EditorActions.language("x + y", "<pre><code>x + y</code></pre>"));
    }
}
