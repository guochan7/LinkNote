package linknote.ui;

import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.TextInputControl;
import javafx.scene.control.TitledPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import linknote.model.PaperData;

import java.io.IOException;
import java.util.List;
import java.util.Objects;

public final class PaperEditor extends TitledPane {
    private final TextArea authors = lines();
    private final TextField year = new TextField();
    private final TextField venue = new TextField();
    private final TextField doi = new TextField();
    private final TextField url = new TextField();
    private final TextArea question = lines();
    private final TextArea method = lines();
    private final TextArea contributions = lines();
    private final TextArea limitations = lines();
    private final TextField scope = new TextField();
    private final List<TextInputControl> inputs = List.of(authors, year, venue, doi, url, question, method,
            contributions, limitations, scope);
    private List<String> savedText;
    private PaperData savedPaper;

    public PaperEditor(Runnable onEdit) {
        setId("paper-editor");
        setText("论文信息");
        setAnimated(false);
        setMaxHeight(Region.USE_PREF_SIZE);
        var fields = new GridPane(8, 7);
        fields.getStyleClass().add("paper-fields");
        List<String> labels = List.of("作者", "年份", "发表渠道", "DOI", "链接", "研究问题", "方法", "贡献", "局限", "材料范围");
        List<String> ids = List.of("authors", "year", "venue", "doi", "url", "question", "method", "contributions",
                "limitations", "scope");
        for (int row = 0; row < inputs.size(); row++) {
            var input = inputs.get(row);
            var label = new Label(labels.get(row));
            label.setLabelFor(input);
            input.setId("paper-" + ids.get(row));
            input.setPromptText("未知");
            input.textProperty().addListener((ignored, before, after) -> onEdit.run());
            GridPane.setHgrow(input, Priority.ALWAYS);
            fields.addRow(row, label, input);
        }
        authors.setPromptText("未知，多个作者每行一位");
        contributions.setPromptText("未知，每行一项");
        limitations.setPromptText("未知，每行一项");
        scope.setPromptText("未知，例如 abstract");
        var scroll = new ScrollPane(fields);
        scroll.setFitToWidth(true);
        scroll.setPrefViewportHeight(212);
        setContent(scroll);
        managedProperty().bind(visibleProperty());
        display(null);
    }

    public void display(PaperData paper) {
        setVisible(paper != null);
        if (paper == null) {
            return;
        }
        authors.setText(String.join("\n", paper.authors()));
        year.setText(Objects.toString(paper.year(), ""));
        venue.setText(Objects.toString(paper.venue(), ""));
        doi.setText(Objects.toString(paper.doi(), ""));
        url.setText(Objects.toString(paper.url(), ""));
        question.setText(Objects.toString(paper.researchQuestion(), ""));
        method.setText(Objects.toString(paper.method(), ""));
        contributions.setText(String.join("\n", paper.contributions()));
        limitations.setText(String.join("\n", paper.limitations()));
        scope.setText(Objects.toString(paper.evidenceScope(), ""));
        markSaved(paper);
    }

    public boolean isDirty() {
        return isVisible() && !snapshot().equals(savedText);
    }

    public void markSaved(PaperData saved) {
        savedPaper = saved;
        savedText = snapshot();
    }

    private List<String> snapshot() {
        return inputs.stream().map(TextInputControl::getText).toList();
    }

    public PaperData draft() throws IOException {
        return new PaperData(list(authors, savedPaper.authors()), year(), text(venue, savedPaper.venue()),
                text(doi, savedPaper.doi()), text(url, savedPaper.url()),
                text(question, savedPaper.researchQuestion()), text(method, savedPaper.method()),
                list(contributions, savedPaper.contributions()), list(limitations, savedPaper.limitations()),
                text(scope, savedPaper.evidenceScope()));
    }

    private Integer year() throws IOException {
        if (!changed(year)) {
            return savedPaper.year();
        }
        String value = year.getText().strip();
        if (value.isEmpty()) {
            return null;
        }
        if (!value.matches("[0-9]{1,4}") || Integer.parseInt(value) == 0) {
            throw new IOException("年份请输入 1 至 9999 之间的整数，未知时可留空。");
        }
        return Integer.valueOf(value);
    }

    private boolean changed(TextInputControl input) {
        return !input.getText().equals(savedText.get(inputs.indexOf(input)));
    }

    private String text(TextInputControl input, String previous) {
        if (!changed(input)) {
            return previous;
        }
        String value = input.getText().strip();
        return value.isEmpty() ? null : value;
    }

    private List<String> list(TextArea input, List<String> previous) {
        if (!changed(input)) {
            return previous;
        }
        return input.getText().lines().map(String::strip).filter(line -> !line.isEmpty()).toList();
    }

    private static TextArea lines() {
        var area = new TextArea();
        area.setPrefRowCount(2);
        area.setWrapText(true);
        return area;
    }
}
