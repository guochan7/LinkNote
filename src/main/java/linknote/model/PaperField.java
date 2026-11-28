package linknote.model;

import java.util.List;
import java.util.Map;

public enum PaperField {
    TITLE("title", "标题"),
    AUTHORS("authors", "作者"),
    YEAR("year", "年份"),
    VENUE("venue", "发表渠道"),
    DOI("doi", "DOI"),
    URL("url", "链接"),
    QUESTION("research_question", "研究问题"),
    METHOD("method", "方法"),
    CONTRIBUTIONS("contributions", "贡献"),
    LIMITATIONS("limitations", "局限");

    private final String key;
    private final String label;

    PaperField(String key, String label) {
        this.key = key;
        this.label = label;
    }

    public String key() {
        return key;
    }

    public String label() {
        return label;
    }

    public Object value(PaperData paper) {
        return switch (this) {
            case TITLE -> null;
            case AUTHORS -> paper.authors();
            case YEAR -> paper.year();
            case VENUE -> paper.venue();
            case DOI -> paper.doi();
            case URL -> paper.url();
            case QUESTION -> paper.researchQuestion();
            case METHOD -> paper.method();
            case CONTRIBUTIONS -> paper.contributions();
            case LIMITATIONS -> paper.limitations();
        };
    }

    public static PaperData merge(PaperData paper, Map<PaperField, Object> selected, String scope) {
        return new PaperData(strings(AUTHORS, paper, selected), (Integer) value(YEAR, paper, selected),
                (String) value(VENUE, paper, selected), (String) value(DOI, paper, selected),
                (String) value(URL, paper, selected), (String) value(QUESTION, paper, selected),
                (String) value(METHOD, paper, selected), strings(CONTRIBUTIONS, paper, selected),
                strings(LIMITATIONS, paper, selected), scope);
    }

    private static Object value(PaperField field, PaperData paper, Map<PaperField, Object> selected) {
        return selected.getOrDefault(field, field.value(paper));
    }

    private static List<String> strings(PaperField field, PaperData paper, Map<PaperField, Object> selected) {
        return ((List<?>) value(field, paper, selected)).stream().map(String.class::cast).toList();
    }
}
