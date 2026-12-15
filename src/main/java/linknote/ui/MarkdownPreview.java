package linknote.ui;

import com.vladsch.flexmark.ast.Code;
import com.vladsch.flexmark.ast.FencedCodeBlock;
import com.vladsch.flexmark.ast.IndentedCodeBlock;
import com.vladsch.flexmark.ast.Link;
import com.vladsch.flexmark.ast.LinkRef;
import com.vladsch.flexmark.ast.Reference;
import com.vladsch.flexmark.ast.HtmlInline;
import com.vladsch.flexmark.ast.Heading;
import com.vladsch.flexmark.ast.Image;
import com.vladsch.flexmark.ast.ImageRef;
import com.vladsch.flexmark.ast.Paragraph;
import com.vladsch.flexmark.ast.Text;
import com.vladsch.flexmark.ext.tables.TableCell;
import com.vladsch.flexmark.ext.tables.TablesExtension;
import com.vladsch.flexmark.ext.wikilink.WikiImage;
import com.vladsch.flexmark.ext.wikilink.WikiLink;
import com.vladsch.flexmark.ext.wikilink.WikiLinkExtension;
import com.vladsch.flexmark.html.HtmlRenderer;
import com.vladsch.flexmark.html.HtmlWriter;
import com.vladsch.flexmark.html.renderer.NodeRenderer;
import com.vladsch.flexmark.html.renderer.NodeRendererContext;
import com.vladsch.flexmark.html.renderer.NodeRenderingHandler;
import com.vladsch.flexmark.parser.Parser;
import com.vladsch.flexmark.util.ast.Block;
import com.vladsch.flexmark.util.ast.Document;
import com.vladsch.flexmark.util.ast.Node;
import com.vladsch.flexmark.util.ast.TextCollectingVisitor;
import com.vladsch.flexmark.util.data.MutableDataSet;
import com.vladsch.flexmark.util.sequence.BasedSequence;
import linknote.links.WikiReference;
import linknote.model.MarkdownImageReference;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

public final class MarkdownPreview {
    public record FormulaRange(int start, int end, boolean display) { }
    public record FormulaContext(FormulaRange range, String nearby, String missingDelimiter) { }

    private static final Pattern HTML_TAG = Pattern.compile("<(/?)([a-zA-Z][a-zA-Z0-9-]*)(?=\\s|/?>)");
    private static final Pattern SENTENCE_BREAK = Pattern.compile("[。！？!?\\n]|\\.(?=\\s|$)");
    private static final Set<String> VOID_TAGS = Set.of("area", "base", "br", "col", "embed", "hr", "img", "input",
            "link", "meta", "param", "source", "track", "wbr");
    private final Parser parser;
    private final MutableDataSet options;
    private final HtmlRenderer textRenderer;
    private final HtmlRenderer readOnlyRenderer;

    public MarkdownPreview() {
        options = new MutableDataSet()
                .set(Parser.EXTENSIONS, List.of(WikiLinkExtension.create(), TablesExtension.create()))
                .set(WikiLinkExtension.IMAGE_LINKS, true)
                .set(HtmlRenderer.ESCAPE_HTML, true)
                .set(HtmlRenderer.DO_NOT_RENDER_LINKS, true);
        parser = Parser.builder(options).customInlineParserExtensionFactory(new MathSyntax.Factory()).build();
        textRenderer = renderer(null, true);
        readOnlyRenderer = renderer(null, false);
    }

    private HtmlRenderer renderer(LocalImages images, boolean linkNavigation) {
        return HtmlRenderer.builder(options).nodeRendererFactory(ignored -> new LocalRenderer(images, linkNavigation)).build();
    }

    public List<String> wikiTargets(String markdown) {
        return wikiReferences(markdown).stream().map(WikiReference::target).distinct().toList();
    }

    public List<WikiReference> wikiReferences(String markdown) {
        var references = new ArrayList<WikiReference>();
        for (var node : parse(markdown).getDescendants()) {
            if (node instanceof WikiLink link) {
                String target = wikiTarget(link);
                if (!target.isEmpty()) {
                    references.add(new WikiReference(target, link.getStartOffset(), link.getEndOffset()));
                }
            }
        }
        return List.copyOf(references);
    }

    public List<MarkdownImageReference> imageReferences(String markdown) {
        var document = parse(markdown);
        var references = new ArrayList<MarkdownImageReference>();
        for (var node : document.getDescendants()) {
            if (node instanceof Image image && !insideImage(image)) {
                var url = image.getUrl();
                references.add(new MarkdownImageReference(url.unescape(), url.getStartOffset(),
                        url.getEndOffset(), "", ""));
            } else if (node instanceof ImageRef image && !insideImage(image)) {
                var definition = image.getReferenceNode(document);
                String destination = definition == null ? "" : definition.getUrl().unescape();
                String title = definition == null || definition.getTitleOpeningMarker().isEmpty() ? "" :
                        " " + definition.getTitleOpeningMarker() + definition.getTitle() + definition.getTitleClosingMarker();
                references.add(new MarkdownImageReference(destination, image.getStartOffset(), image.getEndOffset(),
                        "![" + image.getText() + "](", title + ")"));
            }
        }
        return List.copyOf(references);
    }

    /** Compare the entire document, including markup that straddles a selection. */
    public boolean preservesMarkup(String original, String proposed) {
        return protectedParts(original).equals(protectedParts(proposed));
    }

    private List<String> protectedParts(String source) {
        var parts = new ArrayList<String>();
        for (var node : parse(source).getDescendants()) {
            if (node instanceof MathSyntax.Formula || node instanceof WikiLink || node instanceof WikiImage
                    || node instanceof Image || node instanceof ImageRef || node instanceof Code
                    || node instanceof FencedCodeBlock || node instanceof IndentedCodeBlock
                    || node instanceof Link || node instanceof LinkRef || node instanceof Reference) {
                parts.add(node.getClass().getSimpleName() + ":" + node.getChars().toString().stripTrailing());
            }
        }
        parts.sort(String::compareTo);
        return parts;
    }

    public boolean hasTitleHeading(String markdown, String title) {
        for (var node = parse(markdown).getFirstChild(); node != null; node = node.getNext()) {
            if (node instanceof Heading heading && heading.getLevel() == 1
                    && new TextCollectingVisitor().collectAndGetText(heading).strip().equals(title)) {
                return true;
            }
        }
        return false;
    }

    public Optional<FormulaRange> formulaAt(String markdown, int caret) {
        return closedFormula(markdown, caret, 0).map(FormulaContext::range);
    }

    public record MathTarget(int from, int to, String source, boolean display, String nearby) {
        public String wrapped(String latex) {
            String mark = display ? "$$" : "$";
            return mark + latex + mark;
        }
    }

    /** Return the exact editor span to replace, including any existing delimiters. */
    public Optional<MathTarget> mathTarget(String text, int start, int end) {
        if (start < 0 || start > end || end > text.length()) return Optional.empty();
        for (Node node : parse(text).getDescendants()) {
            if (node.getEndOffset() <= start || node.getStartOffset() >= end) {
                if (start != end || !(node instanceof MathSyntax.Formula)) continue;
            }
            if (node instanceof Code || node instanceof IndentedCodeBlock || node instanceof FencedCodeBlock
                    || node instanceof Image || node instanceof Link || node instanceof WikiLink) return Optional.empty();
            if (node instanceof MathSyntax.Formula f) {
                int from = f.getStartOffset(), to = f.getEndOffset();
                if (start >= from && end <= to) {
                    return Optional.of(new MathTarget(from, to, f.source.toString(), f.display, nearbyText(text, f, 400)));
                }
                if (start < to && end > from) return Optional.empty();
            }
        }
        if (end > start) {
            String selected = text.substring(start, end);
            if (selected.isBlank() || selected.contains("$") || selected.contains("\n")
                    || selected.contains("[[") || selected.indexOf(96) >= 0) return Optional.empty();
            String probe = text.substring(0, start) + "$x$" + text.substring(end);
            return closedFormula(probe, start + 1, 400)
                    .filter(c -> c.range.start == start + 1)
                    .map(c -> new MathTarget(start, end, selected, false, c.nearby));
        }
        int lineEnd = text.indexOf('\n', start);
        int limit = lineEnd < 0 ? text.length() : lineEnd;
        return formulaContextAt(text, limit, 400)
                .filter(c -> !c.missingDelimiter.isEmpty() && start >= c.range.start - c.missingDelimiter.length())
                .map(c -> new MathTarget(c.range.start - c.missingDelimiter.length(), c.range.end,
                        text.substring(c.range.start, c.range.end), c.range.display, c.nearby));
    }

    public Optional<FormulaContext> formulaContextAt(String markdown, int caret, int maxNearby) {
        var closed = closedFormula(markdown, caret, maxNearby);
        if (closed.isPresent() || caret <= 0 || caret > markdown.length()
                || caret < markdown.length() && "\r\n".indexOf(markdown.charAt(caret)) < 0) {
            return closed;
        }
        // Probe a private copy. The Markdown parser remains the authority on code and escapes.
        int dollar = markdown.lastIndexOf('$', caret - 1);
        if (dollar < 0 || caret - dollar > 1200) return Optional.empty();
        boolean display = dollar > 0 && markdown.charAt(dollar - 1) == '$';
        int start = dollar + 1;
        int line = markdown.lastIndexOf('\n', dollar) + 1;
        String content = markdown.substring(start, caret);
        String prefix = markdown.substring(line, dollar);
        if (content.isBlank() || content.contains("[[") || prefix.chars().filter(c -> c == '\u0060').count() % 2 != 0
                || content.matches("(?s).*\\b[A-Za-z]{2,}\\s+[A-Za-z]{2,}\\b.*")
                        && !content.matches("(?s).*[=+*/^_\\\\-].*")
                || content.matches("(?s)\\d+(?:[.,]\\d+)?\\s+[A-Za-z]{2,}.*")
                || content.matches("(?s).*\\R\\s*\\R.*")
                || (display && !markdown.substring(line, dollar - 1).isBlank())
                || (!display && (content.contains("\n") || content.matches("[\\d., ]+")))
                || !content.matches("(?s)[a-zA-Z0-9\\\\({\\[+\\-\\s^_=*/.,|:!%&<>}~\\])]+")) {
            return Optional.empty();
        }
        String delimiter = display ? "$$" : "$";
        String probe = markdown.substring(0, caret) + "x" + delimiter + markdown.substring(caret);
        return closedFormula(probe, caret, maxNearby)
                .filter(c -> c.range.start == start && c.range.end == caret + 1 && c.range.display == display)
                .map(c -> new FormulaContext(new FormulaRange(start, caret, display), c.nearby, delimiter));
    }

    private Optional<FormulaContext> closedFormula(String markdown, int caret, int maxNearby) {
        for (var node : parse(markdown).getDescendants()) {
            if (node instanceof MathSyntax.Formula formula) {
                int start = formula.source.getStartOffset();
                int end = formula.source.getEndOffset();
                if (caret >= start && caret <= end && markdown.substring(start, end).contentEquals(formula.source)) {
                    var range = new FormulaRange(start, end, formula.display);
                    String nearby = maxNearby > 0 ? nearbyText(markdown, formula, maxNearby) : "";
                    return Optional.of(new FormulaContext(range, nearby, ""));
                }
            }
        }
        return Optional.empty();
    }

    private static String nearbyText(String markdown, MathSyntax.Formula formula, int limit) {
        Node container = formula.getParent();
        while (container != null && !(container instanceof Paragraph || container instanceof TableCell)) {
            container = container.getParent();
        }
        if (container == null) {
            return "";
        }
        String left = markdown.substring(container.getStartOffset(), formula.getStartOffset()).stripTrailing();
        String right = markdown.substring(formula.getEndOffset(), container.getEndOffset()).stripLeading();
        if (formula.display) {
            if (left.isEmpty() && container.getPrevious() instanceof Paragraph previous) {
                left = previous.getChars().toString().strip();
            }
            if (right.isEmpty() && container.getNext() instanceof Paragraph next) {
                right = next.getChars().toString().strip();
            }
        } else {
            var match = SENTENCE_BREAK.matcher(left);
            int sentenceStart = 0;
            while (match.find()) {
                sentenceStart = match.end();
            }
            left = left.substring(sentenceStart).strip();
            match = SENTENCE_BREAK.matcher(right);
            right = (match.find() ? right.substring(0, match.end()) : right).strip();
        }
        if (!formula.display) {
            String preceding = markdown.substring(container.getStartOffset(), formula.getStartOffset()).stripTrailing();
            String earlier = preceding.substring(0, preceding.length() - left.length());
            if (container.getPrevious() instanceof Paragraph previous) {
                earlier = previous.getChars() + "\n" + earlier;
            }
            var lines = earlier.split("\\R");
            for (int i = lines.length - 1; i >= Math.max(0, lines.length - 3); i--) {
                String value = lines[i].strip();
                if (value.indexOf(96) < 0 && !value.contains("](") && value.matches(
                        ".*(\\$[^$]+\\$|三角形|直角边|夹角|半径|直径|底边|质量|速度|表示|定义|设|其中|记为|令|代表|分子|分母|[a-zA-Z]\\s*[=为是]|(?i:\\bwhere\\b|\\blet\\b)).*")) {
                    left = (value + "\n" + left).strip();
                }
            }
        }
        int leftBudget = right.isEmpty() ? limit : Math.max(limit * 2 / 3, limit - right.length() - 1);
        int leftStart = Math.max(0, left.length() - leftBudget);
        if (leftStart > 0 && leftStart < left.length() && Character.isLowSurrogate(left.charAt(leftStart))) {
            leftStart++;
        }
        left = left.substring(leftStart).stripLeading();
        int separator = left.isEmpty() || right.isEmpty() ? 0 : 1;
        int rightEnd = Math.min(right.length(), Math.max(0, limit - left.length() - separator));
        if (rightEnd > 0 && Character.isHighSurrogate(right.charAt(rightEnd - 1))) {
            rightEnd--;
        }
        right = right.substring(0, rightEnd).stripTrailing();
        String text = (left + (left.isEmpty() || right.isEmpty() ? "" : "\n") + right).strip();
        Node block = container;
        while (block.getParent() != null && !(block.getParent() instanceof Document)) {
            block = block.getParent();
        }
        for (var before = block.getPrevious(); before != null; before = before.getPrevious()) {
            if (before instanceof Heading heading) {
                String title = new TextCollectingVisitor().collectAndGetText(heading).strip();
                String withTitle = text.isEmpty() ? title : title + "\n" + text;
                return withTitle.length() <= limit ? withTitle : text;
            }
        }
        return text;
    }

    private static boolean insideImage(com.vladsch.flexmark.util.ast.Node node) {
        for (var ancestor = node.getParent(); ancestor != null; ancestor = ancestor.getParent()) {
            if (ancestor instanceof Image || ancestor instanceof ImageRef || ancestor instanceof WikiImage) {
                return true;
            }
        }
        return false;
    }

    public String render(String markdown) {
        return render(markdown, null, null);
    }

    public String render(String markdown, Path root, Path file) {
        var html = root == null ? textRenderer : renderer(new LocalImages(root, file), true);
        return render(markdown, html, root != null);
    }

    public String renderReadOnly(String markdown) {
        return render(markdown, readOnlyRenderer, false);
    }

    String article(String markdown, Path root, Path file) {
        return renderer(new LocalImages(root, file), true).render(parse(markdown));
    }

    static String previewShell() {
        return page("<main id=\"article\"></main>", true, true);
    }

    private String render(String markdown, HtmlRenderer html, boolean allowLocalImages) {
        String body = html.render(parse(markdown));
        boolean hasMath = body.contains("class=\"math-inline\"") || body.contains("class=\"math-display\"");
        return page(body, allowLocalImages, hasMath);
    }

    private static String page(String body, boolean allowLocalImages, boolean hasMath) {
        String policy = hasMath ? KaTeXAssets.policy() : "default-src 'none'; style-src 'unsafe-inline'";
        if (allowLocalImages) {
            policy += "; img-src data:";
        }
        return """
                <!doctype html><html lang="zh-CN"><head><meta charset="utf-8">
                <meta http-equiv="Content-Security-Policy" content="%s">
                %s
                <style>
                body{margin:0;padding:16px 18px 32px;color:#24332f;background:#fff;
                     font:16px/1.8 "Microsoft YaHei UI","Microsoft YaHei","Segoe UI",sans-serif;
                     overflow-wrap:break-word;word-break:normal}
                main{max-width:50em;margin:auto}
                h1,h2,h3,h4,h5,h6{line-height:1.48;margin:1.55em 0 .6em;color:#183e33;font-weight:700}
                h1{font-size:24px;padding-bottom:.36em;border-bottom:2px solid #d5e7de}
                h2{font-size:20px;border-left:4px solid #43816b;padding-left:10px}
                h3{font-size:17px;color:#215d4e}
                h4,h5,h6{font-size:16px}
                body>:first-child,main>:first-child{margin-top:0}
                p{margin:.6em 0 .9em}
                ul,ol{padding-left:1.55em;margin:.55em 0}
                li{margin:.27em 0}
                li>ul,li>ol{margin:.25em 0}
                hr{border:0;border-top:1px solid #d6e2db;margin:1.7em 0}
                code{font: .91em/1.6 Consolas,"Microsoft YaHei UI",monospace;background:#eef4f1;
                     color:#165445;padding:.12em .28em;border-radius:4px;word-break:break-all}
                pre{background:#f2f6f4;border:1px solid #dce6e0;border-radius:7px;padding:12px 14px;
                    overflow-x:auto;line-height:1.55;tab-size:4}
                pre code{background:transparent;padding:0;color:#243833;word-break:normal}
                blockquote{margin:1em 0;padding:8px 13px;background:#f3f8f5;border-left:3px solid #79a992;
                           color:#3d574e;font-size:.95em}
                blockquote p{margin:.26em 0}
                a[data-linknote-target],a[data-section]{color:#12664e;text-decoration:underline;cursor:pointer}
                a[data-section]{text-decoration:none}
                a[data-section]:hover{text-decoration:underline}
                img{max-width:100%%;height:auto}
                .image-unavailable{color:#8b422e}
                .table-scroll{overflow-x:auto;margin:1em 0;border:1px solid #d7e4dc;border-radius:6px}
                table{border-collapse:collapse;width:100%%;font-size:15px;line-height:1.62}
                th,td{border:1px solid #dce5dd;padding:7px 10px;vertical-align:top;text-align:left;min-width:4em;
                    word-wrap:break-word;overflow-wrap:anywhere}
                td:first-child{min-width:5em}
                th{background:#eaf3ee;color:#224c3e;font-weight:600}
                tr:nth-child(even){background:#f7faf8}
                .math-display{display:block;max-width:100%%;overflow-x:auto;padding:.28em 0;text-align:center}
                .math-inline{display:inline-block;max-width:100%%;vertical-align:middle;overflow-x:auto;overflow-y:hidden}
                .math-inline .katex{font-size:1.05em}
                .math-error{color:#9d4028}
                .katex-display{margin:.35em 0}
                .math-display .katex-display>.katex{width:max-content;min-width:100%%;text-align:center}
                .math-display.pending{height:3.6em;overflow:hidden}
                .pending{visibility:hidden}
                </style></head><body>
                %s%s</body></html>
                """.formatted(policy, hasMath ? KaTeXAssets.style() : "", body, hasMath ? KaTeXAssets.script() : "");
    }

    // A standalone "=" or "-" inside $$...$$ is an operator, not a Setext heading.
    // Mask only those operators while parsing, then restore original source and offsets.
    private static final Pattern DISPLAY_BLOCK = Pattern.compile("(?m)^\\$\\$[ \\t]*\\R((?:(?!\\$\\$)[^\\r\\n]++\\R)++)\\$\\$[ \\t]*$");
    private static final Pattern OPERATOR = Pattern.compile("(?m)^[ \\t]*([=-])[ \\t]*$");

    private Document parseMathBlocks(String text) {
        if (!text.contains("$$") || !OPERATOR.matcher(text).find()) return parser.parse(text);
        var blocks = DISPLAY_BLOCK.matcher(text);
        var masked = new StringBuilder(text);
        var operators = new java.util.TreeSet<Integer>();
        while (blocks.find()) {
            if (blocks.end(1) - blocks.start(1) > 4094) continue;
            var op = OPERATOR.matcher(text).region(blocks.start(1), blocks.end(1));
            while (op.find()) {
                operators.add(op.start(1));
                masked.setCharAt(op.start(1), '+');
            }
        }
        if (operators.isEmpty()) return parser.parse(text);
        var parsed = parser.parse(masked.toString());
        var original = BasedSequence.of(text);
        var found = new ArrayList<MathSyntax.Formula>();
        for (var node : parsed.getDescendants()) {
            if (node instanceof MathSyntax.Formula formula && formula.display) {
                var inside = operators.subSet(formula.getStartOffset(), formula.getEndOffset());
                if (inside.isEmpty()) continue;
                inside.clear();
                found.add(formula);
            }
        }
        if (found.isEmpty()) return parser.parse(text);
        // Identical syntax in a fenced example must still render verbatim.
        if (!operators.isEmpty()) {
            for (int at : operators) masked.setCharAt(at, text.charAt(at));
            var starts = new java.util.HashSet<Integer>();
            for (var f : found) starts.add(f.getStartOffset());
            found.clear();
            parsed = parser.parse(masked.toString());
            for (var node : parsed.getDescendants()) {
                if (node instanceof MathSyntax.Formula f && f.display && starts.remove(f.getStartOffset())) found.add(f);
            }
            if (!starts.isEmpty()) return parser.parse(text);
        }
        for (var f : found) {
            f.insertBefore(new MathSyntax.Formula(original.subSequence(f.getStartOffset(), f.getEndOffset()),
                    original.subSequence(f.source.getStartOffset(), f.source.getEndOffset()), true));
            f.unlink();
        }
        return parsed;
    }

    private Document parse(String markdown) {
        Document document = parseMathBlocks(markdown);
        if (markdown.indexOf('<') < 0) {
            return document;
        }
        var openTags = new ArrayDeque<String>();
        var literalLinks = new ArrayList<WikiLink>();
        // Inline tags and the text they enclose are separate nodes in the Markdown tree.
        for (var node : document.getDescendants()) {
            if (node instanceof Block || node instanceof TableCell) {
                openTags.clear();
            } else if (node instanceof HtmlInline html) {
                updateHtmlScope(openTags, html.getChars().toString());
            } else if (!openTags.isEmpty() && node instanceof WikiLink link) {
                literalLinks.add(link);
            }
        }
        for (WikiLink link : literalLinks) {
            link.insertBefore(new Text(link.getChars()));
            link.unlink();
        }
        return document;
    }

    private static void updateHtmlScope(ArrayDeque<String> openTags, String source) {
        var matcher = HTML_TAG.matcher(source);
        if (!matcher.lookingAt()) {
            return;
        }
        String name = matcher.group(2).toLowerCase(Locale.ROOT);
        if (!matcher.group(1).isEmpty()) {
            if (name.equals(openTags.peek())) {
                openTags.pop();
            }
        } else if (!source.endsWith("/>") && !VOID_TAGS.contains(name)) {
            openTags.push(name);
        }
    }

    private static String wikiTarget(WikiLink link) {
        String source = link.getChars().toString();
        String target = source.substring(2, source.length() - 2).strip();
        if (target.isEmpty() || target.indexOf('|') >= 0 || target.indexOf('#') >= 0
                || target.indexOf('[') >= 0 || target.indexOf(']') >= 0
                || target.indexOf('\\') >= 0 || target.codePoints().anyMatch(Character::isISOControl)) {
            return "";
        }
        return target;
    }

    private static final class LocalRenderer implements NodeRenderer {
        private final LocalImages images;
        private final boolean linkNavigation;

        private LocalRenderer(LocalImages images, boolean linkNavigation) {
            this.images = images;
            this.linkNavigation = linkNavigation;
        }

        @Override
        public Set<NodeRenderingHandler<?>> getNodeRenderingHandlers() {
            return Set.of(
                    new NodeRenderingHandler<>(WikiLink.class, this::wikiLink),
                    new NodeRenderingHandler<>(Link.class, this::sectionLink),
                    new NodeRenderingHandler<>(MathSyntax.Formula.class, this::formula),
                    new NodeRenderingHandler<>(WikiImage.class, (node, context, html) -> html.text(node.getChars())),
                    new NodeRenderingHandler<>(Image.class,
                            (node, context, html) -> image(node.getText().unescape(), node.getUrl().unescape(), html)),
                    new NodeRenderingHandler<>(ImageRef.class, (node, context, html) -> {
                        var reference = node.getReferenceNode(context.getDocument());
                        image(node.getText().unescape(), reference == null ? "" : reference.getUrl().unescape(), html);
                    }));
        }

        private void image(String alt, String destination, HtmlWriter html) {
            if (images == null) {
                html.text(alt);
                return;
            }
            try {
                String dataUri = images.readDataUri(destination);
                html.attr("alt", alt).attr("src", dataUri).withAttr().tagVoid("img");
            } catch (IOException problem) {
                html.attr("class", "image-unavailable").withAttr().tag("span")
                        .text("图片无法显示（" + alt + "） · " + (destination.isBlank() ? "引用未定义" : destination)
                                + " · " + problem.getMessage()).tag("/span");
            }
        }

        private void sectionLink(Link link, NodeRendererContext context, HtmlWriter html) {
            String url = link.getUrl().unescape();
            boolean jump = linkNavigation && url.startsWith("#") && url.length() > 1;
            if (jump) html.attr("href", "#").attr("data-section", url.substring(1)).withAttr().tag("a");
            context.renderChildren(link);
            if (jump) html.tag("/a");
        }

        private void wikiLink(WikiLink link, NodeRendererContext context, HtmlWriter html) {
            String target = wikiTarget(link);
            if (!linkNavigation || target.isEmpty()) {
                html.text(link.getChars());
                return;
            }
            html.attr("href", "#").attr("data-linknote-target", target)
                    .withAttr().tag("a").text(target).tag("/a");
        }

        private void formula(MathSyntax.Formula formula, NodeRendererContext context, HtmlWriter html) {
            html.attr("class", formula.display ? "math-display" : "math-inline")
                    .withAttr().tag("span").text(formula.source).tag("/span");
        }
    }
}
