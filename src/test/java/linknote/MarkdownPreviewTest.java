package linknote;

import linknote.ui.MarkdownPreview;
import linknote.links.LinkIndex;
import linknote.links.NoteCatalog;
import linknote.model.Note;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MarkdownPreviewTest {
    private final MarkdownPreview preview = new MarkdownPreview();

    @Test
    void separatesRegisterNamesFromEquations() {
        assertTrue(preview.formulaAt("$t0=&a[i]，$t1=&a[j]。", 3).isEmpty());
        assertTrue(preview.formulaAt("$t0=2$，$t1=3$", 2).isPresent());
        assertTrue(preview.formulaAt("若 $A_1,\\ldots,A_n$ 相互独立", 6).isPresent());
    }

    @Test
    void protectsRepeatedMarkupEvenWhenMoved() {
        for (var part : List.of("$a$", "$$x$$", "[[A]]", "![a](assets/p.png)", "\u0060a\u0060",
                "~~~java\nint a;\n~~~", "[a](url)", "![x][ref]\n\n[ref]: file.jpg")) {
            assertTrue(preview.preservesMarkup("标题\n\n" + part, part + "\n\n标题"), part);
            assertFalse(preview.preservesMarkup(part, "段落"), part);
            assertFalse(preview.preservesMarkup(part, part + "\n\n" + part), part);
        }
    }

    @Test
    void locatesDraftOnlyForCompletionAndKeepsDefinitionsInSection() {
        String body = "# 旧\n质量无关\n\n## 动能\n设质量 m，速度 v。\n$E_k =";
        var found = preview.formulaContextAt(body, body.length(), 400).orElseThrow();
        assertTrue(found.nearby().contains("质量 m"));
        assertFalse(found.nearby().contains("无关"));
        assertEquals("", preview.formulaContextAt(body, body.length(), 0).orElseThrow().nearby());
        assertTrue(preview.formulaAt(body, body.length()).isEmpty());
        String multi = "$$\nx^2+\ny^2=";
        assertTrue(preview.formulaContextAt(multi, multi.length(), 0).orElseThrow().range().display());
        for (String invalid : List.of("~~~java\n$x=", "    $x=", "\\$x=", "价格 $100", "$100 for lunch", "$some text", "\u0060$x=", "$$$x=", "$x\n文本", "$x$后文", "单价 $ 5")) {
            assertTrue(preview.formulaContextAt(invalid, invalid.length(), 400).isEmpty(), invalid);
        }
        assertTrue(preview.formulaContextAt("\u0060$x=\u0060", 4, 0).isEmpty());
    }

    @Test
    void locatesOnlyRealFormulaSourceRangesIncludingMultilineDisplay() {
        String source = "前文 $x^2+y^2=$ 后文\n\n$$\n\\frac{a}{b}\n$$\n\n"
                + "\u0060$ignored_inline$\u0060\n\n~~~md\n$ignored_block$\n~~~\n\n未闭合 $open";
        int inlineStart = source.indexOf("x^2");
        int inlineEnd = source.indexOf("=$") + 1;
        assertEquals(new MarkdownPreview.FormulaRange(inlineStart, inlineEnd, false),
                preview.formulaAt(source, inlineEnd).orElseThrow());
        assertTrue(preview.formulaAt(source, inlineStart - 1).isEmpty());

        int displayStart = source.indexOf("$$") + 2;
        int displayEnd = source.indexOf("\n$$", displayStart) + 1;
        var display = preview.formulaAt(source, source.indexOf("{a") + 2).orElseThrow();
        assertEquals(new MarkdownPreview.FormulaRange(displayStart, displayEnd, true), display);
        assertEquals("\n\\frac{a}{b}\n", source.substring(display.start(), display.end()));
        assertTrue(preview.formulaAt(source, source.indexOf("ignored_inline") + 1).isEmpty());
        assertTrue(preview.formulaAt(source, source.indexOf("ignored_block") + 1).isEmpty());
        assertTrue(preview.formulaAt(source, source.length()).isEmpty());
    }

    @Test
    void takesOnlyLocalSentenceOrNearbyParagraphsWhenContextIsEnabled() {
        String inline = "# 勾股定理\n\n其他说明。斜边记为 c，所以 $a^2+b^2=$。另一件事情。\n";
        int caret = inline.indexOf("=$") + 1;
        String context = preview.formulaContextAt(inline, caret, 400).orElseThrow().nearby();
        assertEquals("勾股定理\n斜边记为 c，所以\n。", context);
        assertEquals("", preview.formulaContextAt(inline, caret, 0).orElseThrow().nearby());
        assertTrue(preview.formulaContextAt(inline, caret, 1).orElseThrow().nearby().length() <= 1);

        String display = "# 旧小节\n\n旧小节内容。\n\n# 分式\n\n分子 a，分母 b。\n\n"
                + "$$\n\\frac{a}{b}\n$$\n\n当前小节的解释。\n\n# 下一小节\n\n无关内容。";
        var nearby = preview.formulaContextAt(display, display.indexOf("{a") + 2, 400).orElseThrow();
        assertEquals("分式\n分子 a，分母 b。\n当前小节的解释。", nearby.nearby());
    }

    @Test
    void rendersMarkdownAndCreatesALocalLinkOnlyForPlainWikiLinks() {
        String markdown = "# 标题\n\n- 了解 [[缓存局部性]]\n\n"
                + "```text\n[[code block]]\n```\n\n"
                + "`[[inline code]]`\n\n[[缓存局部性|别名]]\n\n[[notes/cache#章节]]";
        String html = preview.render(markdown);

        assertTrue(html.contains("<h1>标题</h1>"));
        assertTrue(html.contains("<li>了解 "));
        assertTrue(html.contains("href=\"#\" data-linknote-target=\"缓存局部性\""));
        assertTrue(html.contains("<code>[[inline code]]</code>"));
        assertTrue(html.contains("[[code block]]"));
        assertTrue(html.contains("[[缓存局部性|别名]]"));
        assertEquals(1, html.split("data-linknote-target=\"", -1).length - 1);
    }

    @Test
    void indexesOnlySavedWikiLinksAndDeduplicatesPaths() {
        Path root = Path.of("vault").toAbsolutePath();
        var source = new Note(UUID.randomUUID(), "A", root.resolve("a.md"), null,
                "[[B]] [[B]] [[./b]] `[[C]]`\n\n```\n[[C]]\n```\n\n[[缺失]]", "");
        var target = new Note(UUID.randomUUID(), "B", root.resolve("b.md"), null, "", "");
        var codeOnly = new Note(UUID.randomUUID(), "C", root.resolve("c.md"), null, "", "");
        var notes = List.of(source, target, codeOnly);
        var index = new LinkIndex(new NoteCatalog(root, notes), notes, preview::wikiReferences);

        assertEquals(List.of(source), index.backlinks(target));
        assertEquals(List.of(source), index.referencesToTitle("B"));
        assertTrue(index.backlinks(codeOnly).isEmpty());
        assertEquals(List.of("B", "./b", "缺失"), preview.wikiTargets(source.body()));

        var updated = new Note(source.id(), source.title(), source.path(), null, "", "");
        var afterSave = List.of(updated, target, codeOnly);
        assertTrue(new LinkIndex(new NoteCatalog(root, afterSave), afterSave, preview::wikiReferences)
                .backlinks(target).isEmpty());
    }

    @Test
    void keepsRawHtmlAndImageRequestsOutOfPreview() {
        String html = preview.render("""
                <script>alert('unsafe')</script>

                ![示例](https://example.invalid/example.png)

                ![[图片]]
                """);

        assertFalse(html.contains("<script>"));
        assertFalse(html.contains("<img"));
        assertFalse(html.contains("https://example.invalid/example.png"));
        assertTrue(html.contains("示例"));
    }

    @Test
    void resolvesNestedRelativeImagesAndDeclinesMissingRemoteAndEscapingPaths(
            @org.junit.jupiter.api.io.TempDir Path root) throws Exception {
        var folder = java.nio.file.Files.createDirectories(root.resolve("notes"));
        var assets = java.nio.file.Files.createDirectories(root.resolve("assets"));
        var image = new java.awt.image.BufferedImage(2, 2, java.awt.image.BufferedImage.TYPE_INT_RGB);
        assertTrue(javax.imageio.ImageIO.write(image, "png", assets.resolve("本地 图.png").toFile()));
        assertTrue(javax.imageio.ImageIO.write(image, "png", root.resolve("outside.png").toFile()));
        String html = preview.render("""
                ![本地](../assets/本地%20图.png)

                ![引用][id]

                [id]: ../assets/本地%20图.png

                ![缺失](../assets/missing.png)

                ![远程](https://example.invalid/test.png)

                ![越界](../assets/%2e%2e/outside.png)
                """, root, folder.resolve("report.md"));
        assertEquals(2, html.split("src=\"data:image/png;base64,", -1).length - 1);
        assertEquals(3, html.split("class=\"image-unavailable\"", -1).length - 1);
        assertTrue(html.contains("https://example.invalid/test.png"));
        assertFalse(html.contains("src=\"https://example.invalid"));
    }

    @Test
    void readOnlyPreviewPreservesFormattingWithoutLinksOrRemoteImages() {
        String source = "# 摘要\n\n- **结论**，见 [[另一篇]] 和 [站点](https://example.invalid/)。"
                + "\n\n![图](https://example.invalid/plot.png)\n\n<script>alert('unsafe')</script>";
        var html = preview.renderReadOnly(source);
        assertTrue(html.contains("<h1>摘要</h1>"));
        assertTrue(html.contains("<strong>结论</strong>"));
        assertTrue(html.contains("[[另一篇]]"));
        assertFalse(html.contains("<a "));
        assertFalse(html.contains("<img "));
        assertFalse(html.contains("<script>alert"));
        assertTrue(preview.render(source).contains("data-linknote-target=\"另一篇\""));
    }

    @Test
    void treatsWikiLinksInsideHtmlAsLiteralInBothPreviewAndIndex() {
        String markdown = """
                正常 [[A]] <CoDe>**[[B]]**</cOdE> <span><em>[[C]]</em></span> <br> [[D]] <tag/> [[E]]。

                <pre>
                [[F]]
                </pre>

                正常 [[G]]。
                """;

        assertEquals(List.of("A", "D", "E", "G"), preview.wikiTargets(markdown));
        String html = preview.render(markdown);
        assertTrue(html.contains("[[B]]"));
        assertTrue(html.contains("[[C]]"));
        assertTrue(html.contains("[[F]]"));
        assertEquals(4, html.split("data-linknote-target=\"", -1).length - 1);
    }

    @Test
    void keepsLaterMarkdownBlocksAndTableCellsOutsideUnclosedInlineHtml() {
        String markdown = """
                # 标题 <code>[[标题代码]]

                正文 [[正文链接]]。

                | 左边 | 右边 |
                | --- | --- |
                | <code>[[表格代码]] | [[表格链接]] |
                """;

        assertEquals(List.of("正文链接", "表格链接"), preview.wikiTargets(markdown));
    }

    @Test void wholeExpressionSelectionAndBoundaries() {
        for (String raw : List.of("$S=$", "$ S=$", "$S= $", "$ S = $", "$$ S = $$", "$$\na=b\n$$", "$ S =", "$x^")) {
            for (int i=0; i<=raw.length(); i++) {
                var target = preview.mathTarget(raw, i, i).orElseThrow(() -> new AssertionError(raw));
                assertEquals(0, target.from());
                assertEquals(raw.length(), target.to());
            }
        }
        for (String text : List.of("~~~c\n$x$\n~~~", "\u0060$x$\u0060", "价格 $12.50", "价格 $10 和 $20", "\\$x",
                "    v=x", "[[x]]", "[x](abc)")) {
            int i = Math.max(0, text.indexOf('x'));
            assertTrue(preview.mathTarget(text, i, i).isEmpty(), text);
            if (i > 0) assertTrue(preview.mathTarget(text, i, i + 1).isEmpty(), text);
        }
        assertTrue(preview.mathTarget("$a$ 和 $b$", 1, 8).isEmpty());
        assertEquals("x+y", preview.mathTarget("选择 x+y。", 3, 6).orElseThrow().source());
    }

    @Test void multilineOperatorsKeepOffsetsAndCode() {
        String expr = "\\boxed{\nP(A)\n=\na\n-\nb\n}";
        String doc = "概述\n\n$$\n" + expr + "\n$$\n\n[[目标]]";
        var target = preview.mathTarget(doc,doc.indexOf("P(A)"),doc.indexOf("P(A)")).orElseThrow();
        assertEquals(expr,target.source().strip());
        assertEquals("$$\n"+expr+"\n$$",doc.substring(target.from(),target.to()));
        assertEquals(List.of("目标"),preview.wikiTargets(doc));
        assertTrue(preview.render("标题\n===\n\n"+doc).contains("<h1>标题</h1>"));
        String mixed = "~~~text\n"+doc+"\n~~~\n\n"+doc;
        assertTrue(preview.render(mixed).contains("\n=\n"));
        assertEquals(expr,preview.mathTarget(mixed,mixed.lastIndexOf("P(A)"),mixed.lastIndexOf("P(A)"))
                .orElseThrow().source().strip());
    }

    @Test void onlyInternalSectionsAreClickable() {
        String html = preview.render("[跳转](#中文标题) [站点](https://example.com) [危险](javascript:alert)");
        assertTrue(html.contains("data-section=\"中文标题\""));
        assertFalse(html.contains("href=\"https:"));
        assertFalse(html.contains("href=\"javascript:"));
        assertFalse(preview.renderReadOnly("[标题](#a)").contains("data-section=\"a\""));
    }
}
