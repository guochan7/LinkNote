package linknote.model;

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
}
