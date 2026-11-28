package linknote.ui;

import javafx.scene.web.WebView;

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
}
