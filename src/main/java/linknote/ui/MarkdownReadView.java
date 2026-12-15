package linknote.ui;

import javafx.beans.value.ChangeListener;
import javafx.beans.value.ObservableValue;
import javafx.concurrent.Worker;
import javafx.scene.web.WebView;

import java.util.function.Consumer;

final class MarkdownReadView {
    private final MarkdownPreview markdown = new MarkdownPreview();
    private final WebView view = new WebView();

    MarkdownReadView(String id) {
        view.setId(id);
        view.setMinSize(0, 80);
        view.setContextMenuEnabled(false);
        view.getEngine().setCreatePopupHandler(features -> null);
    }

    WebView view() {
        return view;
    }

    void show(String source) {
        view.getEngine().loadContent(markdown.renderReadOnly(source), "text/html");
    }

    void showFormula(String body, boolean display, Consumer<Boolean> checked) {
        String delimiter = display ? "$$" : "$";
        String source = delimiter + body + delimiter;
        int start = delimiter.length();
        var expected = new MarkdownPreview.FormulaRange(start, start + body.length(), display);
        if (markdown.formulaAt(source, start).filter(expected::equals).isEmpty()) {
            checked.accept(false);
            return;
        }
        var engine = view.getEngine();
        engine.getLoadWorker().stateProperty().addListener(new ChangeListener<Worker.State>() {
            @Override
            public void changed(ObservableValue<? extends Worker.State> states, Worker.State before, Worker.State state) {
                if (state == Worker.State.SUCCEEDED || state == Worker.State.FAILED) {
                    states.removeListener(this);
                    var html = state == Worker.State.SUCCEEDED ? engine.getDocument() : null;
                    var rendered = html == null ? null : html.getElementsByTagName("math");
                    checked.accept(rendered != null && rendered.getLength() == 1);
                }
            }
        });
        String html = markdown.renderReadOnly(source).replace("</style></head>", """
                body { padding: 8px 10px; font-size: 19px; text-align: center; }
                p { margin: 0; }
                </style></head>""");
        engine.loadContent(html, "text/html");
    }
}
