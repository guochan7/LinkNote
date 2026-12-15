package linknote.ui;

import com.vladsch.flexmark.ast.BlockQuote;
import com.vladsch.flexmark.ast.FencedCodeBlock;
import com.vladsch.flexmark.parser.Parser;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;

final class CodeCompletion {
    record Candidate(String label, int start, int end, String insertion, int cursor) { }

    record Block(int start, int end, boolean closed, int quoteDepth, Language language) {
        boolean contains(int caret) {
            return caret >= start && (closed ? caret < end : caret <= end);
        }
    }

    private static final Parser MARKDOWN = Parser.builder().build();
    private static final String IDENTIFIER = "([\\p{L}\\p{Nl}_$][\\p{L}\\p{N}\\p{M}_$]*)";
    private static final Pattern QUALIFIED_NAME = Pattern.compile(IDENTIFIER + "(?:(?:\\.|::)" + IDENTIFIER + ")*");
    private static final String QUOTES = "\"(?:\\\\[^\\r\\n]|[^\"\\\\\\r\\n])*+(?:\"|(?=\\R|\\z))"
            + "|'(?:\\\\[^\\r\\n]|[^'\\\\\\r\\n])*+(?:'|(?=\\R|\\z))";
    private static final String TRIPLE_DOUBLE = "\"\"\"[\\s\\S]*?(?:\"\"\"|\\z)";
    private static final String TRIPLE_SINGLE = "'''[\\s\\S]*?(?:'''|\\z)";
    private static final String C_COMMENTS = "//[^\\r\\n]*+|/\\*[\\s\\S]*?(?:\\*/|\\z)";
    private static final String HASH_COMMENT = "#[^\\r\\n]*+";
    private static final String JS_TEMPLATE = "\\x60(?:\\\\[\\s\\S]|[^\\x60\\\\])*+(?:\\x60|\\z)";
    private static final Set<String> RESERVED = Set.of("return", "break", "continue", "new", "void", "def",
            "function", "class", "import", "public", "private", "protected", "static", "const", "var", "let");
    private static final int MAX_BLOCK_NAMES = 16;

    enum Language {
        C("C", C_COMMENTS),
        CPP("C++", C_COMMENTS),
        JAVA("Java", C_COMMENTS + "|" + TRIPLE_DOUBLE),
        PYTHON("Python", HASH_COMMENT + "|" + TRIPLE_DOUBLE + "|" + TRIPLE_SINGLE),
        JAVASCRIPT("JavaScript", C_COMMENTS + "|" + JS_TEMPLATE),
        OTHER("无词表", C_COMMENTS + "|" + HASH_COMMENT);

        private final String label;
        private final Pattern tokens;

        Language(String label, String nonNames) {
            this.label = label;
            this.tokens = Pattern.compile(nonNames + "|" + QUOTES + "|" + IDENTIFIER);
        }

        String key() {
            return name().toLowerCase(Locale.ROOT);
        }

        @Override
        public String toString() {
            return label;
        }

        static Language fromMarker(String marker) {
            return switch (marker.toLowerCase(Locale.ROOT)) {
                case "c" -> C;
                case "cpp", "c++" -> CPP;
                case "java" -> JAVA;
                case "py", "python" -> PYTHON;
                case "js", "javascript" -> JAVASCRIPT;
                default -> OTHER;
            };
        }
    }

    private final Function<Language, List<String>> words;
    private String parsedText = "";
    private List<Block> blocks = List.of();

    CodeCompletion(Function<Language, List<String>> words) {
        this.words = words;
    }

    static boolean validWord(String word) {
        return word.length() <= 96 && QUALIFIED_NAME.matcher(word).matches();
    }

    Block blockAt(String text, int caret) {
        if (caret < 0 || caret > text.length()) {
            return null;
        }
        if (!parsedText.equals(text)) {
            blocks = findBlocks(text);
            parsedText = text;
        }
        for (var block : blocks) {
            if (block.contains(caret)) {
                return block;
            }
        }
        return null;
    }

    List<Candidate> suggest(String text, int caret) {
        var block = blockAt(text, caret);
        if (block == null || caret == block.start()) {
            return List.of();
        }
        int start = prefixStart(text, caret, block.start());
        if (start == caret || !identifierStart(text.codePointAt(start))) {
            return List.of();
        }
        String prefix = text.substring(start, caret);
        var language = block.language();
        var matches = new LinkedHashSet<String>();
        var tokens = language.tokens.matcher(text).region(block.start(), block.end());
        while (tokens.find() && tokens.start() < start) {
            if (tokens.end() > start) {
                return List.of();
            }
            String name = tokens.group(1);
            if (name != null && name.length() <= 96 && !RESERVED.contains(name) && matches.size() < MAX_BLOCK_NAMES) {
                addMatching(matches, prefix, name);
            }
        }
        for (String name : words.apply(language)) {
            addMatching(matches, prefix, name);
        }
        var candidates = new ArrayList<Candidate>(matches.size());
        if (language == Language.JAVA) {
            if ("sout".startsWith(prefix)) {
                String out = "System.out.println(";
                candidates.add(new Candidate("sout · 标准输出", start, caret, out + ");", out.length()));
            }
            if ("fori".startsWith(prefix)) {
                String indent = indentation(text, caret, block);
                String loop = "for (int i = 0; i < n; i++) {\n" + indent + "    ";
                candidates.add(new Candidate("fori · 下标循环", start, caret, loop + "\n" + indent + "}", loop.length()));
            }
            if ("return".startsWith(prefix) && prefix.length() < 6) matches.add("return");
        }
        for (String name : matches) {
            candidates.add(new Candidate(name, start, caret, name, name.length()));
        }
        return List.copyOf(candidates);
    }

    String indentation(String text, int caret, Block block) {
        int start = lineStart(text, caret);
        int end = start;
        int remainingQuotes = block.quoteDepth();
        while (end < caret) {
            char character = text.charAt(end);
            if (character == '>' && remainingQuotes > 0) {
                remainingQuotes--;
            } else if (character != ' ' && character != '\t') {
                break;
            }
            end++;
        }
        return text.substring(start, end);
    }

    private static List<Block> findBlocks(String text) {
        if (!text.contains("~~~") && !text.contains("\u0060\u0060\u0060")) {
            return List.of();
        }
        var result = new ArrayList<Block>();
        for (var node : MARKDOWN.parse(text).getDescendants()) {
            if (!(node instanceof FencedCodeBlock fence)) {
                continue;
            }
            int newline = text.indexOf('\n', fence.getOpeningMarker().getEndOffset());
            if (newline < 0) {
                continue;
            }
            var closing = fence.getClosingMarker();
            int end = closing.isEmpty() ? fence.getEndOffset() : lineStart(text, closing.getStartOffset());
            int quoteDepth = 0;
            for (var parent = fence.getParent(); parent != null; parent = parent.getParent()) {
                if (parent instanceof BlockQuote) {
                    quoteDepth++;
                }
            }
            var language = Language.fromMarker(fence.getInfoDelimitedByAny(Character::isWhitespace).toString());
            result.add(new Block(newline + 1, end, !closing.isEmpty(), quoteDepth, language));
        }
        return List.copyOf(result);
    }

    private static int lineStart(String text, int offset) {
        return text.lastIndexOf('\n', offset - 1) + 1;
    }

    private static int prefixStart(String text, int caret, int minimum) {
        int start = wordStart(text, caret, minimum);
        while (start > minimum) {
            int separator = start - 1;
            if (text.charAt(separator) != '.') {
                if (separator <= minimum || text.charAt(separator) != ':' || text.charAt(separator - 1) != ':') {
                    break;
                }
                separator--;
            }
            int previous = wordStart(text, separator, minimum);
            if (previous == separator || !identifierStart(text.codePointAt(previous))) {
                break;
            }
            start = previous;
        }
        return start;
    }

    private static int wordStart(String text, int end, int minimum) {
        int start = end;
        while (start > minimum) {
            int codePoint = text.codePointBefore(start);
            if (!identifierPart(codePoint)) {
                break;
            }
            start -= Character.charCount(codePoint);
        }
        return start;
    }

    private static boolean identifierStart(int codePoint) {
        return Character.isUnicodeIdentifierStart(codePoint) || codePoint == '$' || codePoint == '_';
    }

    static boolean identifierPart(int codePoint) {
        return Character.isUnicodeIdentifierPart(codePoint) || codePoint == '$';
    }

    private static void addMatching(Set<String> matches, String prefix, String name) {
        if (name.startsWith(prefix) && !name.equals(prefix)) {
            matches.add(name);
        }
    }
}
