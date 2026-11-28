package linknote.model;

public record PaperSource(PaperField field, String kind, String locator, boolean verified) {
    public static PaperSource ai(PaperField field, String excerpt, boolean mock) {
        return new PaperSource(field, mock ? "ai_mock" : "ai", excerpt, false);
    }
}
