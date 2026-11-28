package linknote.model;

import java.util.List;

/** User-editable bibliographic and research fields. Source records remain in YAML. */
public record PaperData(List<String> authors, Integer year, String venue, String doi, String url,
                        String researchQuestion, String method, List<String> contributions,
                        List<String> limitations, String evidenceScope) {
    public static final PaperData EMPTY = new PaperData(List.of(), null, null, null, null,
            null, null, List.of(), List.of(), null);

    public PaperData {
        authors = List.copyOf(authors);
        contributions = List.copyOf(contributions);
        limitations = List.copyOf(limitations);
    }
}
