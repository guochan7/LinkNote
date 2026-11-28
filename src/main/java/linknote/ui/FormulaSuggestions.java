package linknote.ui;

import javafx.animation.Animation;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.control.skin.TextAreaSkin;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.VBox;
import javafx.stage.Popup;
import javafx.stage.Window;
import javafx.util.Duration;
import linknote.ai.AIClient;
import linknote.ai.AIService;
import linknote.ai.CompletionTask;
import linknote.ai.NoteSnapshot;

import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

public final class FormulaSuggestions {
    private static final Duration INPUT_PAUSE = Duration.millis(800);
    private static final long SEND_INTERVAL = TimeUnit.SECONDS.toNanos(3);
    private static final long FAILURE_BACKOFF = TimeUnit.SECONDS.toNanos(10);
    private static final int CACHE_LIMIT = 32;

    public record Target(NoteSnapshot snapshot, long locationRevision, String document, int caret,
                         MarkdownPreview.FormulaContext formula) {
        public CompletionTask task() {
            var range = formula.range();
            String nearby = formula.nearby();
            int limit = Math.min(nearby.length(), Math.max(0, CompletionTask.CONTEXT_LIMIT - (range.end() - range.start())));
            if (limit < nearby.length() && limit > 0 && Character.isHighSurrogate(nearby.charAt(limit - 1))) {
                limit--;
            }
            return new CompletionTask(document.substring(range.start(), caret), document.substring(caret, range.end()),
                    nearby.substring(0, limit), range.display());
        }
    }

    @FunctionalInterface
    public interface Insertion {
        void apply(Target target, String suggestion, boolean mock) throws IOException;
    }

    private record Candidate(Target target, CompletionTask task, String fragment, boolean mock) { }

    private final TextArea editor;
    private final Path settingsFile;
    private final Function<Boolean, Target> capture;
    private final Predicate<Target> current;
    private final Insertion insert;
    private final Consumer<String> status;
    private final Function<String, AIClient> makeMock;
    private final AISettings connection;
    private final boolean mock;
    private final PauseTransition delay = new PauseTransition();
    private final Popup popup = new Popup();
    private final LinkedHashMap<CompletionTask, CompletionTask.CompletionResult> cache = new LinkedHashMap<>();
    private FormulaSuggestionSettings settings;
    private AIService service;
    private CompletableFuture<AIService.Result<CompletionTask.CompletionResult>> pending;
    private Candidate shown;
    private Candidate reusable;
    private Label fragmentLabel;
    private long editSequence;
    private long generation;
    private long lastSent;
    private long autoBackoffUntil;
    private boolean inserting;
    private boolean hasHint;

    public FormulaSuggestions(TextArea editor, Path settingsFile, Function<Boolean, Target> capture,
                              Predicate<Target> current, Insertion insert, Consumer<String> status,
                              Function<String, AIClient> makeMock, boolean preferMock) {
        this.editor = editor;
        this.settingsFile = settingsFile;
        this.capture = capture;
        this.current = current;
        this.insert = insert;
        this.status = status;
        this.makeMock = makeMock;
        connection = new AISettings(preferMock);
        mock = preferMock || !connection.hasKey();
        settings = FormulaSuggestionSettings.read(settingsFile);
        popup.setHideOnEscape(false);
        popup.setAutoHide(true);
        popup.setConsumeAutoHidingEvents(false);
        popup.setOnHidden(event -> shown = null);
        editor.addEventFilter(KeyEvent.KEY_PRESSED, this::keyPressed);
        editor.addEventFilter(MouseEvent.MOUSE_PRESSED, event -> dismiss());
        editor.focusedProperty().addListener((property, before, focused) -> {
            if (!focused) {
                dismiss();
            }
        });
        editor.scrollTopProperty().addListener((property, before, after) -> popup.hide());
        editor.scrollLeftProperty().addListener((property, before, after) -> popup.hide());
    }

    public void showSettings(Window owner) {
        dismiss();
        settings.edit(owner, mock ? "Mock · 本机模拟" : connection.targetLabel()).ifPresent(choice -> {
            try {
                choice.write(settingsFile);
                settings = choice;
            } catch (IOException failure) {
                hint("无法保存公式补全设置。");
            }
        });
    }

    public void trigger() {
        editor.requestFocus();
        delay.stop();
        request(true);
    }

    public void documentEdited() {
        invalidate();
        long sequence = ++editSequence;
        if (inserting || (!settings.automatic() && reusable == null)) {
            return;
        }
        Platform.runLater(() -> {
            if (sequence != editSequence || !ready()) {
                return;
            }
            if (reusable != null && reuse()) {
                return;
            }
            reusable = null;
            if (settings.automatic()) {
                schedule(INPUT_PAUSE, () -> request(false));
            }
        });
    }

    public void positionChanged() {
        invalidate();
    }

    public void dismiss() {
        editSequence++;
        reusable = null;
        invalidate();
    }

    private void keyPressed(KeyEvent event) {
        if (event.isAltDown() || event.isShortcutDown() || event.isMetaDown() || event.isShiftDown()) {
            return;
        }
        if (event.getCode() == KeyCode.ESCAPE && (shown != null || pending != null || delay.getStatus() == Animation.Status.RUNNING)) {
            dismiss();
            event.consume();
        } else if (event.getCode() == KeyCode.TAB && shown != null && popup.isShowing()) {
            accept(shown);
            event.consume();
        }
    }

    private boolean ready() {
        return editor.isFocused() && editor.isEditable() && editor.getSelection().getLength() == 0;
    }

    private void request(boolean manual) {
        if (!ready() || (!manual && !settings.automatic()) || pending != null) {
            return;
        }
        var target = capture.apply(settings.nearby());
        if (target == null) {
            if (manual) {
                hint("请把光标放在公式内再请求补全。");
            }
            return;
        }
        try {
            var task = target.task();
            var saved = cache.get(task);
            if (saved != null) {
                propose(target, task, saved, manual);
                return;
            }
            long now = System.nanoTime();
            long earliest = lastSent == 0 ? now : lastSent + SEND_INTERVAL;
            if (!manual && autoBackoffUntil != 0 && autoBackoffUntil > earliest) {
                earliest = autoBackoffUntil;
            }
            if (now < earliest) {
                schedule(Duration.millis((earliest - now) / 1_000_000.0 + 1), () -> {
                    if (current.test(target)) {
                        request(manual);
                    }
                });
                return;
            }
            send(target, task, manual);
        } catch (IllegalArgumentException invalid) {
            if (manual) {
                hint(invalid.getMessage());
            }
        }
    }

    private void send(Target target, CompletionTask task, boolean manual) {
        var client = mock ? makeMock.apply(task.mockAnswer()) : connection.connect();
        service = new AIService(client, ForkJoinPool.commonPool(), mock);
        CompletableFuture<AIService.Result<CompletionTask.CompletionResult>> request;
        lastSent = System.nanoTime();
        try {
            request = service.submit(task, target.snapshot());
        } catch (RuntimeException failure) {
            cleanupRequest();
            autoBackoffUntil = System.nanoTime() + FAILURE_BACKOFF;
            if (manual) {
                hint("无法启动公式补全请求。");
            }
            return;
        }
        if (manual) {
            hint(mock ? "Mock · 正在补全公式" : "正在补全公式");
        }
        pending = request;
        request.whenComplete((result, failure) -> Platform.runLater(() -> {
            if (pending != request) {
                return;
            }
            cleanupRequest();
            if (!ready() || !current.test(target)) {
                return;
            }
            if (failure != null) {
                autoBackoffUntil = System.nanoTime() + FAILURE_BACKOFF;
                if (manual) {
                    hint(AIService.errorMessage(failure));
                }
                return;
            }
            if (cache.size() >= CACHE_LIMIT) {
                cache.remove(cache.keySet().iterator().next());
            }
            cache.put(task, result.value());
            propose(target, task, result.value(), manual);
        }));
    }

    private void propose(Target target, CompletionTask task, CompletionTask.CompletionResult result, boolean manual) {
        if (!result.hasSuggestion()) {
            if (manual) {
                hint("当前公式没有明确的补全建议。可在 AI 面板补充说明。");
            }
            return;
        }
        show(new Candidate(target, task, result.insertion(), mock), manual);
    }

    private boolean reuse() {
        var previous = reusable;
        var next = capture.apply(settings.nearby());
        if (next == null || !next.snapshot().noteId().equals(previous.target().snapshot().noteId())
                || next.snapshot().vaultSessionId() != previous.target().snapshot().vaultSessionId()) {
            return false;
        }
        String before = previous.target().document();
        String after = next.document();
        int caret = previous.target().caret();
        int added = after.length() - before.length();
        if (added <= 0 || added > previous.fragment().length() || next.caret() != caret + added
                || !after.regionMatches(0, before, 0, caret)
                || !after.regionMatches(caret + added, before, caret, before.length() - caret)
                || !after.regionMatches(caret, previous.fragment(), 0, added)) {
            return false;
        }
        CompletionTask task;
        try {
            task = next.task();
        } catch (IllegalArgumentException invalid) {
            return false;
        }
        if (!task.context().equals(previous.task().context()) || !task.right().equals(previous.task().right())
                || task.display() != previous.task().display()
                || !task.left().equals(previous.task().left() + previous.fragment().substring(0, added))) {
            return false;
        }
        String rest = previous.fragment().substring(added);
        reusable = null;
        if (!rest.isEmpty()) {
            fragmentLabel.setText(rest);
            showAtCaret(new Candidate(next, task, rest, previous.mock()));
        }
        return true;
    }

    private void show(Candidate candidate, boolean manual) {
        long expected = ++generation;
        reusable = null;
        var render = new MarkdownReadView("inline-formula-preview");
        render.view().setPrefSize(300, 88);
        render.view().setMouseTransparent(true);
        render.view().setFocusTraversable(false);
        fragmentLabel = new Label(candidate.fragment());
        fragmentLabel.setId("inline-formula-fragment");
        fragmentLabel.setWrapText(true);
        fragmentLabel.setMaxWidth(300);
        fragmentLabel.setStyle("-fx-text-fill: #52616b; -fx-font-family: Consolas;");
        var hint = new Label((candidate.mock() ? "Mock · " : "") + "Tab 采纳 · Esc 关闭");
        hint.setId("inline-formula-mode");
        var box = new VBox(4, fragmentLabel, render.view(), hint);
        box.setStyle("-fx-background-color: #f7f9f8; -fx-padding: 6 9; -fx-border-color: #bccac2;");
        popup.hide();
        popup.getContent().setAll(box);
        var task = candidate.task();
        render.showFormula(task.left() + candidate.fragment() + task.right(), task.display(), valid -> {
            if (expected != generation || !ready() || !current.test(candidate.target())) {
                return;
            }
            if (!valid) {
                if (manual) {
                    hint("建议拼接后无法渲染。");
                }
                return;
            }
            if (showAtCaret(candidate) && manual) {
                hint("公式建议已就绪 · Tab 采纳");
            }
        });
    }

    private boolean showAtCaret(Candidate candidate) {
        if (!(editor.getSkin() instanceof TextAreaSkin skin) || editor.getScene() == null) {
            return false;
        }
        editor.layout();
        var position = editor.localToScreen(skin.getCaretBounds());
        var editorBounds = editor.localToScreen(editor.getBoundsInLocal());
        if (position == null || editorBounds == null || !editorBounds.contains(position.getMinX(), position.getMaxY())) {
            return false;
        }
        popup.show(editor, position.getMinX(), position.getMaxY() + 2);
        shown = candidate;
        reusable = candidate;
        return true;
    }

    private void accept(Candidate candidate) {
        dismiss();
        if (current.test(candidate.target())) {
            inserting = true;
            try {
                insert.apply(candidate.target(), candidate.fragment(), candidate.mock());
            } catch (IOException failure) {
                hint(failure.getMessage());
            } finally {
                inserting = false;
            }
        }
    }

    private void schedule(Duration duration, Runnable action) {
        delay.setDuration(duration);
        delay.setOnFinished(event -> action.run());
        delay.playFromStart();
    }

    private void invalidate() {
        generation++;
        delay.stop();
        var request = pending;
        pending = null;
        if (request != null) {
            request.cancel(true);
        }
        cleanupRequest();
        shown = null;
        popup.hide();
        if (hasHint) {
            hasHint = false;
            status.accept("");
        }
    }

    private void hint(String message) {
        hasHint = true;
        status.accept(message);
    }

    private void cleanupRequest() {
        pending = null;
        if (service != null) {
            service.close();
            service = null;
        }
    }
}
