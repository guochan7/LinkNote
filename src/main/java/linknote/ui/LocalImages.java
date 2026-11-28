package linknote.ui;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Locale;

/** Resolves Markdown image destinations against the note, using only the vault's assets. */
final class LocalImages {
    private static final int MAX_BYTES = 8 * 1024 * 1024;
    private final Path root;
    private final Path note;
    private int remainingBytes = MAX_BYTES;

    LocalImages(Path root, Path note) {
        this.root = root;
        this.note = note;
    }

    String readDataUri(String destination) throws IOException {
        Path file;
        try {
            var uri = URI.create(destination.replace(" ", "%20"));
            String path = uri.getPath();
            if (uri.isAbsolute() || uri.getRawAuthority() != null || uri.getRawQuery() != null
                    || uri.getRawFragment() != null || path == null || path.isBlank()
                    || path.indexOf('\\') >= 0 || path.indexOf(':') >= 0 || Path.of(path).isAbsolute()) {
                throw new IOException("必须使用笔记相对路径");
            }
            file = note.getParent().resolve(path).normalize();
        } catch (IllegalArgumentException invalid) {
            throw new IOException("图片路径无效", invalid);
        }
        Path assets = root.resolve("assets");
        if (!file.startsWith(assets) || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("图片缺失或未位于笔记库 assets 目录");
        }
        Path realFile = file.toRealPath();
        if (!realFile.startsWith(assets) || !assets.toRealPath().equals(assets)) {
            throw new IOException("图片路径超出笔记库 assets 目录");
        }
        String filename = file.getFileName().toString().toLowerCase(Locale.ROOT);
        if (!filename.endsWith(".png") && !filename.endsWith(".jpg") && !filename.endsWith(".jpeg")) {
            throw new IOException("仅支持 PNG 或 JPEG");
        }
        byte[] content;
        try (var input = Files.newInputStream(realFile)) {
            content = input.readNBytes(remainingBytes + 1);
        }
        if (content.length > remainingBytes) {
            throw new IOException("图片超出当前预览的 8 MiB 上限");
        }
        String media = filename.endsWith(".png") ? "image/png" : "image/jpeg";
        if (!matchesFormat(content, media)) {
            throw new IOException("文件与标注的图片格式不符");
        }
        remainingBytes -= content.length;
        return "data:" + media + ";base64," + Base64.getEncoder().encodeToString(content);
    }

    private static boolean matchesFormat(byte[] content, String media) {
        if (media.equals("image/png")) {
            return content.length >= 8 && content[0] == (byte) 0x89 && content[1] == 'P' && content[2] == 'N'
                    && content[3] == 'G' && content[4] == 13 && content[5] == 10 && content[6] == 26 && content[7] == 10;
        }
        return content.length >= 4 && content[0] == (byte) 0xff && content[1] == (byte) 0xd8 && content[2] == (byte) 0xff;
    }
}
