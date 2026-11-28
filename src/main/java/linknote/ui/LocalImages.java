package linknote.ui;

import linknote.storage.ImageAttachments;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Base64;

/** Resolves Markdown image destinations against the note, using only the vault's assets. */
final class LocalImages {
    private final ImageAttachments attachments;
    private final Path note;
    private int remainingBytes = ImageAttachments.MAX_PREVIEW_BYTES;

    LocalImages(Path root, Path note) {
        attachments = new ImageAttachments(root);
        this.note = note;
    }

    String readDataUri(String destination) throws IOException {
        var image = attachments.preview(note, destination, remainingBytes);
        remainingBytes -= image.bytes().length;
        return "data:" + image.mediaType() + ";base64," + Base64.getEncoder().encodeToString(image.bytes());
    }
}
