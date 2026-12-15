package linknote.ui;

import javafx.application.Platform;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.TextArea;
import javafx.scene.control.skin.TextAreaSkin;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseEvent;
import javafx.stage.Popup;
import javafx.stage.Window;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public final class CodeEditorCompletion {
    private static final int ROW_HEIGHT = 28;
    private static final int VISIBLE_ROWS = 6;
    private final TextArea editor;
    private final CompletionWords words;
    private final CodeCompletion completion;
    private final Popup popup = new Popup();
    private final ListView<CodeCompletion.Candidate> candidates = new ListView<>();
    private String suggestedText;
    private int suggestedCaret;
    private long request;

    public CodeEditorCompletion(TextArea editor, Path wordFile) {
        this.editor = editor;
        this.words = new CompletionWords(wordFile);
        this.completion = new CodeCompletion(words::words);
        candidates.setId("code-completion-candidates");
        candidates.setAccessibleText("代码补全候选");
        candidates.setFocusTraversable(false);
        candidates.setFixedCellSize(ROW_HEIGHT);
        candidates.setPrefWidth(270);
        candidates.setCellFactory(list -> new ListCell<>() {
            {
                addEventFilter(MouseEvent.MOUSE_PRESSED, event -> {
                    if (!isEmpty() && event.isPrimaryButtonDown()) {
                        accept(getItem());
                        event.consume();
                    }
                });
            }

            @Override
            protected void updateItem(CodeCompletion.Candidate item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty ? null : item.label());
            }
        });
        popup.getContent().add(candidates);
        popup.setAutoHide(true);
        popup.setConsumeAutoHidingEvents(false);
        popup.setHideOnEscape(false);
        popup.setOnHidden(event -> suggestedText = null);
        editor.addEventFilter(KeyEvent.KEY_PRESSED, this::keyPressed);
        editor.addEventFilter(KeyEvent.KEY_TYPED, this::keyTyped);
        editor.addEventFilter(MouseEvent.MOUSE_PRESSED, event -> dismiss());
        editor.textProperty().addListener((observable, before, after) -> popup.hide());
        editor.selectionProperty().addListener((observable, before, after) -> popup.hide());
        editor.scrollTopProperty().addListener((observable, before, after) -> popup.hide());
        editor.scrollLeftProperty().addListener((observable, before, after) -> popup.hide());
        editor.focusedProperty().addListener((observable, before, focused) -> dismiss());
        editor.editableProperty().addListener((observable, before, editable) -> dismiss());
    }

    public static Path defaultWordFile() {
        var workingDirectory = Path.of("").toAbsolutePath();
        if (Files.isRegularFile(workingDirectory.resolve("src/main/java/linknote/LinkNoteApp.java"))) {
            return workingDirectory.resolve(".linknote/completion_words.json");
        }
        String localData = System.getenv("LOCALAPPDATA");
        Path settings = localData == null || localData.isBlank()
                ? Path.of(System.getProperty("user.home"), ".linknote")
                : Path.of(localData, "LinkNote");
        return settings.resolve("completion_words.json");
    }

    public void showWordSettings(Window owner) {
        dismiss();
        words.reload();
        new CompletionWordSettings(owner, words).show();
    }

    public void dismiss() {
        request++;
        popup.hide();
    }

    private void keyPressed(KeyEvent event) {
        request++;
        if (editor.isEditable() && event.getCode() == KeyCode.SPACE && event.isControlDown()
                && !event.isShiftDown() && !event.isAltDown() && editor.getSelection().getLength() == 0) {
            dismiss();
            showCandidates(editor.getText(), editor.getCaretPosition());
            if (popup.isShowing()) event.consume();
            return;
        }
        if (!editor.isEditable() || event.isShiftDown() || hasShortcutModifier(event)) {
            popup.hide();
            return;
        }
        if (popup.isShowing()) {
            switch (event.getCode()) {
                case UP -> moveSelection(-1);
                case DOWN -> moveSelection(1);
                case TAB -> accept(candidates.getSelectionModel().getSelectedItem());
                case ESCAPE -> dismiss();
                default -> {
                    popup.hide();
                    if (event.getCode() == KeyCode.ENTER) {
                        insertNewline(event);
                    }
                    return;
                }
            }
            event.consume();
        } else if (event.getCode() == KeyCode.ENTER) {
            insertNewline(event);
        }
    }

    private void keyTyped(KeyEvent event) {
        if (!editor.isEditable() || hasShortcutModifier(event) || event.getCharacter().isEmpty()) {
            return;
        }
        String typed = event.getCharacter();
        if (typed.length() == 1 && typePair(typed.charAt(0))) {
            event.consume();
            return;
        }
        int last = typed.codePointBefore(typed.length());
        if (CodeCompletion.identifierPart(last) || last == '.' || last == ':') {
            String before = editor.getText();
            int prefixEnd = editor.getSelection().getStart() + typed.length();
            long expected = ++request;
            // The TextArea updates its text and caret after this event filter.
            Platform.runLater(() -> {
                String text = editor.getText();
                if (expected == request && editor.isFocused() && editor.getCaretPosition() == prefixEnd
                        && !before.equals(text) && text.startsWith(typed, prefixEnd - typed.length())) {
                    showCandidates(text, prefixEnd);
                }
            });
        }
    }

    private static boolean hasShortcutModifier(KeyEvent event) {
        return event.isControlDown() || event.isAltDown() || event.isMetaDown();
    }

    private boolean typePair(char typed) {
        if ("()[]{}'\"".indexOf(typed) < 0 || editor.getSelection().getLength() > 0) {
            return false;
        }
        String text = editor.getText();
        int caret = editor.getCaretPosition();
        var block = completion.blockAt(text, caret);
        if (block == null || ((typed == '\'' || typed == '"') && escaped(text, caret, block.start()))) {
            return false;
        }
        if (caret < block.end() && text.charAt(caret) == typed && ")]}'\"".indexOf(typed) >= 0) {
            dismiss();
            editor.positionCaret(caret + 1);
            return true;
        }
        char closing = switch (typed) {
            case '(' -> ')';
            case '[' -> ']';
            case '{' -> '}';
            case '\'', '"' -> typed;
            default -> 0;
        };
        if (closing == 0) {
            return false;
        }
        dismiss();
        editor.insertText(caret, String.valueOf(typed) + closing);
        editor.positionCaret(caret + 1);
        return true;
    }

    private static boolean escaped(String text, int caret, int start) {
        int cursor = caret;
        while (cursor > start && text.charAt(cursor - 1) == '\\') {
            cursor--;
        }
        return (caret - cursor) % 2 != 0;
    }

    private void insertNewline(KeyEvent event) {
        String text = editor.getText();
        var selection = editor.getSelection();
        var block = completion.blockAt(text, selection.getStart());
        if (block != null && block.contains(selection.getEnd())) {
            editor.replaceSelection("\n" + completion.indentation(text, selection.getStart(), block));
            event.consume();
        }
    }

    private void showCandidates(String text, int caret) {
        List<CodeCompletion.Candidate> result = completion.suggest(text, caret);
        if (result.isEmpty() || !(editor.getSkin() instanceof TextAreaSkin skin)) {
            return;
        }
        editor.layout();
        var position = editor.localToScreen(skin.getCaretBounds());
        if (position == null) {
            return;
        }
        suggestedText = text;
        suggestedCaret = caret;
        candidates.getItems().setAll(result);
        candidates.getSelectionModel().selectFirst();
        candidates.scrollTo(0);
        candidates.setPrefHeight(Math.min(result.size(), VISIBLE_ROWS) * ROW_HEIGHT + 2);
        popup.show(editor, position.getMinX(), position.getMaxY() + 2);
    }

    private void moveSelection(int step) {
        var selection = candidates.getSelectionModel();
        int next = Math.clamp(selection.getSelectedIndex() + step, 0, candidates.getItems().size() - 1);
        selection.select(next);
        candidates.scrollTo(next);
    }

    private void accept(CodeCompletion.Candidate candidate) {
        boolean current = candidate != null && editor.isEditable() && editor.getSelection().getLength() == 0
                && editor.getCaretPosition() == suggestedCaret && editor.getText().equals(suggestedText);
        dismiss();
        if (current) {
            editor.replaceText(candidate.start(), candidate.end(), candidate.insertion());
            editor.positionCaret(candidate.start() + candidate.cursor());
        }
    }
}
