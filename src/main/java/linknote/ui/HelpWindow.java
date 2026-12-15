package linknote.ui;

import javafx.collections.FXCollections;
import javafx.scene.Scene;
import javafx.scene.control.ListView;
import javafx.scene.layout.BorderPane;
import javafx.stage.Stage;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

public final class HelpWindow extends Stage {
    public enum Topic {
        QUICK_START("快速上手", "quick_start"),
        LINKS("双链与反链", "links"),
        GRAPH("笔记图谱", "graph"),
        RENAME("重命名与恢复", "rename"),
        IMAGES("图片与单篇分享", "image_sharing"),
        READING("AI 总结", "reading"),
        WRITING("AI 智能整理", "writing"),
        PAPER("Paper 与论文提取", "paper"),
        FORMULA("AI 公式补全", "formula_completion");

        private final String title;
        private final String resource;

        Topic(String title, String resource) {
            this.title = title;
            this.resource = resource;
        }

        @Override
        public String toString() {
            return title;
        }
    }

    private final ListView<Topic> topics = new ListView<>(FXCollections.observableArrayList(Topic.values()));
    private final MarkdownReadView content = new MarkdownReadView("help-content");

    public HelpWindow(Stage owner) {
        initOwner(owner);
        setTitle("LinkNote 帮助");
        topics.setId("help-topics");
        topics.setAccessibleText("帮助主题");
        topics.setPrefWidth(175);
        topics.getSelectionModel().selectedItemProperty().addListener((ignored, previous, topic) -> {
            if (topic != null) {
                showContent(topic);
            }
        });
        var body = new BorderPane(content.view());
        body.setLeft(topics);
        var scene = new Scene(body, 740, 525);
        scene.getStylesheets().addAll(owner.getScene().getStylesheets());
        setScene(scene);
        setMinWidth(470);
        setMinHeight(330);
    }

    public void open(Topic topic) {
        topics.getSelectionModel().select(topic);
        show();
        toFront();
    }

    private void showContent(Topic topic) {
        try (var input = getClass().getResourceAsStream("/help/" + topic.resource + ".md")) {
            if (input == null) {
                throw new IOException("Missing help topic");
            }
            content.show(new String(input.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException unavailable) {
            content.show("# " + topic.title + "\n\n暂时无法打开这个主题。");
        }
    }
}
