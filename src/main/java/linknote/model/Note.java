package linknote.model;

import java.nio.file.Path;
import java.util.UUID;

/** A saved version of one note. The editor keeps its draft separately. */
public record Note(UUID id, String title, Path path, String yaml, String body, String fingerprint, PaperData paper) {
    public Note(UUID id, String title, Path path, String yaml, String body, String fingerprint) {
        this(id, title, path, yaml, body, fingerprint, null);
    }

    public boolean isPaper() {
        return paper != null;
    }
}
