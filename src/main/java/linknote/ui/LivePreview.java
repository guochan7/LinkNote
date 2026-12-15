package linknote.ui;

import javafx.application.Platform;
import javafx.concurrent.Worker;
import javafx.scene.web.WebEngine;
import netscape.javascript.JSObject;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.events.EventTarget;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/** One trusted WebView shell per editor. Only renderer-produced markup is passed to the shell. */
public final class LivePreview {
    private final Consumer<String> navigate;
    private final MarkdownPreview markdown = new MarkdownPreview();
    private JSObject update;
    private record Request(String source, Path root, Path file) {}
    private Request pending;
    private boolean running;
    private boolean closed;
    private Path displayed;
    private long generation;

    public LivePreview(WebEngine engine, Consumer<String> navigate) {
        this.navigate = navigate;
        engine.getLoadWorker().stateProperty().addListener((obs, from, to) -> {
            if (to != Worker.State.SUCCEEDED || closed) return;
            update = (JSObject) engine.executeScript(script());
            var article = engine.getDocument().getElementById("article");
            ((EventTarget) article).addEventListener("click", event -> {
                if (!(event.getTarget() instanceof Node node)) return;
                for (; node != null; node = node.getParentNode()) {
                    if (node instanceof Element el && el.hasAttribute("data-linknote-target")) {
                        event.preventDefault();
                        String target = el.getAttribute("data-linknote-target");
                        long token = generation;
                        Platform.runLater(() -> { if (!closed && token == generation) navigate.accept(target); });
                        return;
                    }
                }
            }, false);
            start();
        });
        engine.loadContent(MarkdownPreview.previewShell(), "text/html");
    }

    private static String script() {
        try (var in = Objects.requireNonNull(LivePreview.class.getResourceAsStream("/preview.js"))) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public void show(String source, Path root, Path file) {
        generation++;
        if (!Objects.equals(displayed, file)) {
            if (update != null) update.call("call", null, "", true);
            displayed = file;
        }
        pending = new Request(source, root, file);
        start();
    }

    public void invalidate() {
        generation++;
        pending = null;
    }

    public void close() {
        closed = true;
        invalidate();
        update = null;
    }

    private void start() {
        if (running || closed || update == null || pending == null) return;
        var request = pending;
        pending = null;
        long token = generation;
        running = true;
        CompletableFuture.supplyAsync(() -> request.file == null ? "" :
                markdown.article(request.source, request.root, request.file))
                .whenComplete((html, error) -> Platform.runLater(() -> {
                    running = false;
                    if (!closed && token == generation) {
                        update.call("call", null, error == null ? html : "<p>预览生成失败，请检查 Markdown 格式。</p>", false);
                    }
                    start();
                }));
    }
}
