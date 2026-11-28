package linknote.ui;

import com.vladsch.flexmark.ast.FencedCodeBlock;
import com.vladsch.flexmark.parser.Parser;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** Local candidates for the editor, with offsets into the supplied Markdown draft. */
public final class JavaCompletion {
    public enum Kind { KEYWORD, TEMPLATE, VARIABLE }

    public record Candidate(String label, String insertion, Kind kind, int start, int end) {
    }

    private static final Parser MARKDOWN = Parser.builder().build();
    private static final String[] KEYWORDS = ("""
            abstract assert boolean break byte case catch char class continue default do double else enum
            extends final finally float for if implements import instanceof int interface long native
            new package private protected public record return sealed short static super switch synchronized
            this throw throws try var void volatile while yield
            """).trim().split("\\s+");
    private static final Map<String, String> TEMPLATES = Map.of(
            "sout", "System.out.println();",
            "fori", "for (int i = 0; i < length; i++) {\n    \n}");
    private static final Pattern LITERAL = Pattern.compile(
            "//[^\\r\\n]*|/\\*[\\s\\S]*?(?:\\*/|\\z)|\"\"\"[\\s\\S]*?(?:\"\"\"|\\z)"
                    + "|\"(?:\\\\[^\\r\\n]|[^\"\\\\\\r\\n])*(?:\"|(?=\\R|\\z))"
                    + "|'(?:\\\\[^\\r\\n]|[^'\\\\\\r\\n])*(?:'|(?=\\R|\\z))");
    private static final Pattern VARIABLE = Pattern.compile(
            "(?<![\\p{javaJavaIdentifierPart}.])"
                    + "(?:var|byte|short|int|long|float|double|boolean|char|\\p{Lu}[\\p{javaJavaIdentifierPart}]*"
                    + "(?:<[^<>;=\\r\\n]+>)?)(?:\\h*\\[\\h*\\])*\\h+"
                    + "(\\p{javaJavaIdentifierStart}\\p{javaJavaIdentifierPart}*)\\h*(?=[=:;,])");

    private JavaCompletion() {
    }

    public static List<Candidate> suggest(String markdown, int caret) {
        if (caret <= 0 || caret > markdown.length()) {
            return List.of();
        }
        int start = caret;
        while (start > 0) {
            int point = markdown.codePointBefore(start);
            if (!Character.isJavaIdentifierPart(point)) {
                break;
            }
            start -= Character.charCount(point);
        }
        if (start == caret || !Character.isJavaIdentifierStart(markdown.codePointAt(start))) {
            return List.of();
        }
        for (var node : MARKDOWN.parse(markdown).getDescendants()) {
            if (!(node instanceof FencedCodeBlock fence)
                    || !"java".equalsIgnoreCase(fence.getInfoDelimitedByAny(Character::isWhitespace).toString())) {
                continue;
            }
            int bodyStart = markdown.indexOf('\n', fence.getOpeningMarker().getEndOffset()) + 1;
            var closing = fence.getClosingMarker();
            int bodyEnd = closing.isEmpty() ? fence.getEndOffset()
                    : markdown.lastIndexOf('\n', closing.getStartOffset() - 1) + 1;
            if (bodyStart > 0 && start >= bodyStart && caret <= bodyEnd) {
                return candidates(markdown.substring(bodyStart, bodyEnd), bodyStart, start, caret);
            }
        }
        return List.of();
    }

    private static List<Candidate> candidates(String code, int offset, int start, int end) {
        int prefixStart = start - offset;
        String prefix = code.substring(prefixStart, end - offset);
        var literals = LITERAL.matcher(code);
        var blanked = new StringBuilder(code.substring(0, prefixStart));
        while (literals.find() && literals.start() <= prefixStart) {
            if (literals.end() > prefixStart) {
                return List.of();
            }
            blanked.replace(literals.start(), literals.end(), " ".repeat(literals.end() - literals.start()));
        }
        var matches = new LinkedHashMap<String, Candidate>();
        var variables = VARIABLE.matcher(blanked);
        while (variables.find()) {
            String name = variables.group(1);
            add(matches, prefix, name, name, Kind.VARIABLE, start, end);
        }
        for (String keyword : KEYWORDS) {
            add(matches, prefix, keyword, keyword, Kind.KEYWORD, start, end);
        }
        TEMPLATES.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(template ->
                add(matches, prefix, template.getKey(), template.getValue(), Kind.TEMPLATE, start, end));
        return List.copyOf(matches.values());
    }

    private static void add(Map<String, Candidate> matches, String prefix, String label, String insertion,
                            Kind kind, int start, int end) {
        if (label.startsWith(prefix) && (!insertion.equals(prefix))) {
            matches.putIfAbsent(label, new Candidate(label, insertion, kind, start, end));
        }
    }
}
