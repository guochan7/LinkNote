package linknote.ui;

import javafx.scene.control.Button;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuItem;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.TextFormatter;
import javafx.scene.input.Clipboard;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCombination;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;

import java.util.regex.Pattern;

public final class EditorActions {
    private final TextArea editor;
    private final CodeEditorCompletion code;
    private final MarkdownPreview markdown;
    private boolean smart;
    private final TextField query = new TextField();
    private final Label result = new Label();
    private final HBox findBar = new HBox(5);

    public EditorActions(TextArea editor, MarkdownPreview markdown) {
        this.editor = editor;
        this.markdown = markdown;
        code = new CodeEditorCompletion(editor);
        query.setId("find-query");
        query.setPromptText("查找当前正文");
        query.setPrefColumnCount(9);
        query.setMinWidth(50);
        HBox.setHgrow(query, Priority.ALWAYS);
        query.textProperty().addListener((o, before, after) -> result.setText(""));
        var previous = new Button("↑");
        var next = new Button("↓");
        var close = new Button("×");
        previous.setAccessibleText("上一处");
        next.setAccessibleText("下一处");
        close.setAccessibleText("关闭查找");
        previous.setOnAction(e -> find(true));
        next.setOnAction(e -> find(false));
        close.setOnAction(e -> closeFind());
        findBar.getChildren().addAll(query, result, previous, next, close);
        findBar.getStyleClass().add("find-bar");
        findBar.managedProperty().bind(findBar.visibleProperty());
        findBar.setVisible(false);
        findBar.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == KeyCode.ESCAPE) closeFind();
            else if (e.getCode() == KeyCode.ENTER) find(e.isShiftDown());
            else return;
            e.consume();
        });
        var menu = new ContextMenu(editing());
        menu.setOnShowing(event -> {
            for (var item : menu.getItems()) {
                item.setDisable(!editor.isEditable() && !"copy".equals(item.getId()) && !"select-all".equals(item.getId()));
            }
        });
        editor.setContextMenu(menu);
        editor.addEventFilter(KeyEvent.KEY_PRESSED, event -> {
            if (event.isShortcutDown() && event.getCode() == KeyCode.V && !event.isAltDown()) {
                event.consume();
                paste(!event.isShiftDown());
            }
        });
        editor.setTextFormatter(new TextFormatter<>(change -> {
            if (smart && change.isAdded()) {
                String value = insertion(change.getControlText(), change.getRangeStart(), change.getRangeEnd(),
                        change.getText(), Clipboard.getSystemClipboard().getHtml());
                change.setText(value);
                change.selectRange(change.getRangeStart() + value.length(), change.getRangeStart() + value.length());
            }
            return change;
        }));
    }

    public void dismiss() {
        code.dismiss();
    }

    private void paste(boolean detect) {
        if (!editor.isEditable()) return;
        dismiss();
        smart = detect;
        try {
            editor.paste(); // TextArea keeps a separate undo record for a paste.
        } finally {
            smart = false;
        }
    }

    String insertion(String text, int start, int end, String raw, String html) {
        String value = raw.replace("\r\n", "\n").replace('\r', '\n');
        String language = language(value, html);
        if (language == null || code.completion.blockAt(text, start) != null
                || markdown.insideMarkup(text, start, end)) return value;
        return block(text, start, end, fenced(value, language));
    }

    private static String block(String text, int start, int end, String value) {
        String left = start > 0 && text.charAt(start - 1) != '\n' ? "\n" : "";
        String right = end < text.length() && text.charAt(end) != '\n' ? "\n" : "";
        return left + value + right;
    }

    static String fenced(String code, String language) {
        String fence = "```";
        var runs = Pattern.compile("`{3,}").matcher(code);
        while (runs.find()) {
            if (runs.end() - runs.start() >= fence.length()) fence = runs.group() + "`";
        }
        return fence + language + "\n" + code + (code.endsWith("\n") ? "" : "\n") + fence;
    }

    private static final Pattern MARKUP = Pattern.compile(
            "(?m)^\\h*(?:`{3,}|~{3,}|#{2,6} +|\\|.*\\||\\$\\$|[-*] +`|> +`)|\\[\\[.+?]]|\\$[^$\\n]+\\$(?!\\w)");
    private static final Pattern PROSE = Pattern.compile(
            "(?m)^\\h*(?:\\p{IsHan}|[A-Za-z]+\\h+\\p{IsHan}|(?i:use|see|example|note|this)\\h+|"
            + "(?!(?:import|from|git|sudo) )[A-Za-z]+(?: +[a-zA-Z]+){3,}+ *[.!?:]?$|`[^`]+`)");
    private static final Pattern STATEMENT = Pattern.compile(
            "(?m)^\\h*(?:#\\s*(?:include|define|ifdef|ifndef)\\b|(?:if|for|while|switch)\\s*\\(|"
            + "(?:[\\w:<>\\[\\]*&]+\\h+){0,5}[\\w.:>\\[\\]-]+\\h*(?:\\([^;\\n]*\\)\\s*[{;:]|[+*/-]?=[^;\\n]*;|;)|"
            + "typedef\\b|(?:return|throw|using|import|package)\\h+.+;|(?:public |private )?(?:class|struct|enum)\\h+\\w+|"
            + "(?:[\\w.]+\\[.+?]|\\w+\\.\\w+)\\h*(?:[+*/-]?=|\\()|(?:\\+\\+|--)?\\w+(?:\\+\\+|--);|"
            + "[\\w.]+\\(.*\\)\\h*$|\".*?\"\\.\\w+\\(|\\w+\\h*=\\h*\\w+\\([^)]*\\))");
    private static final Pattern ASSEMBLY = Pattern.compile(
            "(?im)^\\h*(?:(?:\\w+:\\h*)?\\w+\\h+[^#\\n]*[$%][a-z0-9]+\\b|\\.(?:data|text|globl)\\b|"
            + "(?:[a-f\\d]+: +)?(?:[a-f\\d]{2} +){2,}|(?:mov|add|sub|cmp|ldr|str|xor)\\w*\\h+\\w+,|nop$|syscall$)");
    private static final Pattern CONSOLE = Pattern.compile(
            "(?m)^\\h*(?:scm> |>>> |\\([\\w?!-]+ +<[\\w-]+>|\\((?:define|lambda|let|cond|if|display)\\b|"
            + "(?:find|git|cd|ls|make|gcc|g\\+\\+|python3?|pip|sudo|echo|cat|grep|export|mkdir|curl|cmake|chmod|ssh|scp|vim|docker|bash|source|readelf|man|ip|type|printf)\\h+\\S|"
            + "[\\w./-]+\\h+--?[a-zA-Z]+\\b)");
    private static final Pattern PYTHON = Pattern.compile(
            "(?m)^\\h*(?:(?:async )?def \\w+\\(|from [\\w.]+ import |import [\\w., ]+$|(?:for|if|while|class) .+:|print\\(|\\w[\\w, ]*=\\h*[\\w.]+\\()");
    private static final Pattern CPP = Pattern.compile(
            "#\\s*include\\s*<(?:vector|iostream|algorithm|bits/|string>|map>|set>)|\\b(?:std::\\w+\\h*[<(;]|using namespace|vector<|cout\\s*<<|cin\\s*>>)");
    private static final Pattern JAVA = Pattern.compile("\\b(?:System\\.out\\.\\w+\\(|import java\\.|public (?:static |class )|String\\s+\\w+\\s*=)");
    private static final Pattern JS = Pattern.compile("(?m)^\\h*(?:console\\.\\w+\\(|(?:async )?function \\w+\\(|(?:const|let|var) \\w+\\s*=)");
    private static final Pattern HTML_CODE = Pattern.compile(
            "(?is)\\s*(?:.*?<!--StartFragment-->)?\\s*<pre\\b[^>]*>.*?</pre>\\s*(?:<!--EndFragment-->.*)?");

    // A null marker means prose. An empty marker means code with an unknown language.
    static String language(String raw, String html) {
        String text = raw.strip();
        if (text.isEmpty() || MARKUP.matcher(text).find()) return null;
        boolean pre = html != null && HTML_CODE.matcher(html).matches();
        if (!pre && PROSE.matcher(text.replaceAll("(?s)/\\*.*?\\*/", "")).find()) return null;
        if (ASSEMBLY.matcher(text).find()) return "";
        if (!pre && text.startsWith("# ") && !PYTHON.matcher(text).find() && !CONSOLE.matcher(text).find()) return null;
        if (CPP.matcher(text).find()) return "cpp";
        if (JAVA.matcher(text).find()) return "java";
        if (JS.matcher(text).find()) return "javascript";
        if (PYTHON.matcher(text).find() && !text.endsWith(";")) return "python";
        if (text.startsWith("#include")) return "c";
        if (CONSOLE.matcher(text).find()) return "";
        return pre || STATEMENT.matcher(text).find() ? "" : null;
    }

    public static MenuItem command(String caption, String id, Runnable action) {
        var item = new MenuItem(caption);
        item.setId(id);
        item.setOnAction(event -> action.run());
        return item;
    }

    public HBox findBar() { return findBar; }

    private void openFind() {
        String selection = editor.getSelectedText();
        if (!selection.isEmpty() && !selection.contains("\n")) query.setText(selection);
        result.setText("");
        findBar.setVisible(true);
        query.requestFocus();
        query.selectAll();
    }

    private void find(boolean back) {
        String text = editor.getText(), key = query.getText();
        if (key.isEmpty()) return;
        int pos = back ? text.lastIndexOf(key, editor.getSelection().getStart() - 1)
                : text.indexOf(key, editor.getSelection().getEnd());
        if (pos < 0) pos = back ? text.lastIndexOf(key) : text.indexOf(key);
        result.setText(pos < 0 ? "未找到" : "");
        if (pos >= 0) editor.selectRange(pos, pos + key.length());
    }

    private void closeFind() {
        findBar.setVisible(false);
        editor.requestFocus();
    }

    private void wrap(String left, String right) {
        var selection = editor.getSelection();
        int cursor = selection.getStart() + left.length();
        editor.replaceSelection(left + editor.getSelectedText() + right);
        editor.selectRange(cursor, cursor + selection.getLength());
        editor.requestFocus();
    }

    private void prefix(String marker) {
        var selection = editor.getSelection();
        String text = editor.getText();
        int start = text.lastIndexOf('\n', selection.getStart() - 1) + 1;
        int end = selection.getEnd();
        if (end > selection.getStart() && text.charAt(end - 1) == '\n') end--;
        else {
            int newline = text.indexOf('\n', end);
            end = newline < 0 ? text.length() : newline;
        }
        String[] lines = text.substring(start, end).split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            if (marker.startsWith("#")) lines[i] = lines[i].replaceFirst("^#{1,6} +", "");
            lines[i] = (marker.equals("1. ") ? (i + 1) + ". " : marker) + lines[i];
        }
        String value = String.join("\n", lines);
        editor.replaceText(start, end, value);
        if (selection.getLength() > 0) editor.selectRange(start, start + value.length());
        else editor.positionCaret(Math.max(start + marker.length(), selection.getStart() + value.length() - (end - start)));
        editor.requestFocus();
    }

    private void insertBlock(String template, int offset) {
        var range = editor.getSelection();
        String value = block(editor.getText(), range.getStart(), range.getEnd(), template);
        editor.replaceSelection(value);
        editor.positionCaret(range.getStart() + value.indexOf(template) + offset);
        editor.requestFocus();
    }

    private static MenuItem shortcut(MenuItem item, String combo) {
        item.setAccelerator(KeyCombination.keyCombination(combo));
        return item;
    }

    public MenuItem[] formatting() {
        var headings = new Menu("标题");
        for (int i = 1; i <= 6; i++) {
            String marker = "#".repeat(i) + " ";
            headings.getItems().add(command(i + " 级标题", "h" + i, () -> prefix(marker)));
        }
        return new MenuItem[] { headings,
                shortcut(command("加粗", "bold", () -> wrap("**", "**")), "Shortcut+B"),
                shortcut(command("斜体", "italic", () -> wrap("*", "*")), "Shortcut+I"),
                command("删除线", "strike", () -> wrap("~~", "~~")),
                command("行内代码", "inline-code", () -> wrap("`", "`")),
                command("无序列表", "bullets", () -> prefix("- ")),
                command("有序列表", "numbers", () -> prefix("1. ")),
                command("引用", "quote", () -> prefix("> ")) };
    }

    public MenuItem[] templates(Runnable image) {
        return new MenuItem[] {
                command("插入图片", "image", image),
                command("笔记链接", "wiki", () -> wrap("[[", "]]")),
                command("超链接", "link", () -> wrap("[", "](https://)")),
                command("代码块", "code-block", () -> {
                    String value = fenced(editor.getSelectedText(), "");
                    insertBlock(value, value.indexOf('\n') + 1);
                }),
                command("行内公式", "inline-math", () -> wrap("$", "$")),
                command("独立公式", "display-math", () -> insertBlock("$$\n" + editor.getSelectedText() + "\n$$", 3)),
                command("表格", "table", () -> insertBlock("| 项目 | 说明 |\n| --- | --- |\n|  |  |", 2)),
                command("分隔线", "separator", () -> insertBlock("\n---\n", 5)) };
    }

    public MenuItem findCommand() {
        return shortcut(command("查找", "find", this::openFind), "Shortcut+F");
    }

    public MenuItem[] editing() {
        return new MenuItem[] {
                command("撤销", "undo", editor::undo), command("重做", "redo", editor::redo),
                command("剪切", "cut", editor::cut), command("复制", "copy", editor::copy),
                command("智能粘贴", "paste", () -> paste(true)),
                command("原样粘贴", "paste-raw", () -> paste(false)), command("全选", "select-all", editor::selectAll)
        };
    }
}
