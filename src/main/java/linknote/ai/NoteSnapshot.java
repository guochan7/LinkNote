package linknote.ai;

import linknote.model.Note;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

public record NoteSnapshot(long vaultSessionId, UUID noteId, long editRevision, String diskFingerprint,
                           String bodyHash, String metadataHash, int selectionStart, int selectionEnd,
                           String selectionHash) {
    public static NoteSnapshot capture(long session, Note note, long revision, String body,
                                       List<String> metadata, int start, int end) {
        return new NoteSnapshot(session, note.id(), revision, note.fingerprint(), hash(body),
                hash(metadata.toString()), start, end, hash(body.substring(start, end)));
    }

    public boolean isCurrent(long session, Note note, long revision) {
        return note != null && session == vaultSessionId && note.id().equals(noteId)
                && revision == editRevision && note.fingerprint().equals(diskFingerprint);
    }

    private static String hash(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
