package linknote.ui;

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
    public record FormulaContext(FormulaRange range, String nearby) { }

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
        return formulaContextAt(markdown, caret, 0).map(FormulaContext::range);
    }

    public Optional<FormulaContext> formulaContextAt(String markdown, int caret, int maxNearby) {
        for (var node : parse(markdown).getDescendants()) {
            if (node instanceof MathSyntax.Formula formula) {
                int start = formula.source.getStartOffset();
                int end = formula.source.getEndOffset();
                if (caret >= start && caret <= end && markdown.substring(start, end).contentEquals(formula.source)) {
                    var range = new FormulaRange(start, end, formula.display);
                    String nearby = maxNearby > 0 ? nearbyText(markdown, formula, maxNearby) : "";
                    return Optional.of(new FormulaContext(range, nearby));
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

    private String render(String markdown, HtmlRenderer html, boolean allowLocalImages) {
        String body = html.render(parse(markdown));
        boolean hasMath = body.contains("class=\"math-inline\"") || body.contains("class=\"math-display\"");
        String policy = hasMath ? KaTeXAssets.policy() : "default-src 'none'; style-src 'unsafe-inline'";
        if (allowLocalImages) {
            policy += "; img-src data:";
        }
        return """
                <!doctype html><html lang="zh-CN"><head><meta charset="utf-8">
                <meta http-equiv="Content-Security-Policy" content="%s">
                %s
                <style>
                body{font:16px/1.7 'Segoe UI','Microsoft YaHei UI',sans-serif;color:#24352e;
                     background:#fff;margin:0;padding:14px 22px;overflow-wrap:break-word}
                h1,h2,h3{color:#20352b;line-height:1.35;font-weight:650}
                h1{font-size:27px;margin:0 0 .45em} h2{font-size:21px;margin-top:1.2em}
                h3{font-size:17px} p{margin:0 0 .8em}
                code{background:#eff3ee;padding:.13em .3em;border-radius:3px}
                pre{background:#f3f5f1;padding:12px;overflow:auto;border-radius:6px}
                pre code{background:transparent;padding:0}
                blockquote{margin-left:0;padding-left:12px;border-left:3px solid #a1c2b0;color:#456357}
                a[data-linknote-target]{color:#166044;font-weight:600;text-decoration:underline}
                img{max-width:100%%;height:auto}
                .image-unavailable{color:#8b422e}
                table{border-collapse:collapse;max-width:100%%;margin:1em 0;color:inherit}
                td,th{border:1px solid #dce5dd;padding:5px 10px}
                th{background:#edf4ef;text-align:left} tr:nth-child(even){background:#f7f9f6}
                .math-display{display:block;overflow-x:auto;padding:2px 0;text-align:center}
                .math-error{color:#9d4028}
                .katex-display{margin:.45em 0}
                </style></head><body>
                %s%s</body></html>
                """.formatted(policy, hasMath ? KaTeXAssets.style() : "", body, hasMath ? KaTeXAssets.script() : "");
    }

    private Document parse(String markdown) {
        Document document = parser.parse(markdown);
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
