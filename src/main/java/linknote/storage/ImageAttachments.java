package linknote.storage;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Locale;
import java.util.UUID;

/** Shared path and image checks for import, preview and sharing. */
public final class ImageAttachments {
    public static final int MAX_PREVIEW_BYTES = 8 * 1024 * 1024;
    private static final int MAX_IMAGE_PIXELS = 16_000_000;
    private final Path assets;

    public record ImageData(String extension, String mediaType, byte[] bytes) { }

    public ImageAttachments(Path root) {
        assets = root.toAbsolutePath().normalize().resolve("assets");
    }

    public String importImage(Path note, Path selected) throws IOException {
        if (!Files.isRegularFile(selected)) {
            throw new IOException("请选择可读取的 PNG 或 JPEG 文件。");
        }
        var image = load(selected.toRealPath(), MAX_PREVIEW_BYTES, true);
        try {
            Files.createDirectory(assets);
        } catch (FileAlreadyExistsException alreadyPresent) {
            // A pre-existing assets directory is checked below before it is used.
        }
        requireAssetsDirectory();
        Path destination = assets.resolve("image-" + UUID.randomUUID() + "." + image.extension());
        Path temporary = Files.createTempFile(assets, ".linknote-image-", ".tmp");
        try {
            Files.write(temporary, image.bytes());
            requireAssetsDirectory();
            Files.move(temporary, destination);
        } finally {
            Files.deleteIfExists(temporary);
        }
        String relative = note.getParent().relativize(destination).toString().replace('\\', '/');
        String filename = selected.getFileName().toString();
        int extension = filename.lastIndexOf('.');
        String alt = (extension < 0 ? filename : filename.substring(0, extension))
                .replace("\\", "\\\\").replace("[", "\\[").replace("]", "\\]")
                .replaceAll("[\\p{Cntrl}]", " ").strip();
        return "![" + (alt.isEmpty() ? "图片" : alt) + "](" + relative + ")";
    }

    public Path resolve(Path note, String destination) throws IOException {
        Path file;
        try {
            var uri = URI.create(destination.replace(" ", "%20"));
            String path = uri.getPath();
            if (uri.isAbsolute() || uri.getRawAuthority() != null || uri.getRawQuery() != null
                    || uri.getRawFragment() != null || path == null || path.isBlank()
                    || path.indexOf('\\') >= 0 || path.indexOf(':') >= 0 || Path.of(path).isAbsolute()) {
                throw new IOException("请重新选择图片，使用笔记相对路径。");
            }
            file = note.getParent().resolve(path).normalize();
        } catch (IllegalArgumentException invalid) {
            throw new IOException("图片路径无效。", invalid);
        }
        if (!file.startsWith(assets) || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("图片缺失或未位于笔记库 assets 目录。");
        }
        requireAssetsDirectory();
        Path real = file.toRealPath();
        if (!real.startsWith(assets)) {
            throw new IOException("图片的真实路径超出笔记库 assets 目录。");
        }
        return real;
    }

    public ImageData preview(Path note, String destination, int remainingBytes) throws IOException {
        return load(resolve(note, destination), remainingBytes, false);
    }

    ImageData readForShare(Path resolved, int remainingBytes) throws IOException {
        requireAssetsDirectory();
        if (!resolved.toRealPath().equals(resolved)) {
            throw new IOException("图片位置已变化，请重新导出。");
        }
        return load(resolved, remainingBytes, true);
    }

    private void requireAssetsDirectory() throws IOException {
        if (!Files.isDirectory(assets, LinkOption.NOFOLLOW_LINKS) || !assets.toRealPath().equals(assets)) {
            throw new IOException("请使用笔记库内的 assets 实体目录。");
        }
    }

    private static ImageData load(Path file, int remainingBytes, boolean decode) throws IOException {
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        boolean png = name.endsWith(".png");
        if (!png && !name.endsWith(".jpg") && !name.endsWith(".jpeg")) {
            throw new IOException("仅支持 PNG 或 JPEG。");
        }
        byte[] bytes;
        try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            bytes = input.readNBytes(remainingBytes + 1);
        }
        if (bytes.length > remainingBytes) {
            throw new IOException("图片超出 8 MiB 的预览与分享上限。");
        }
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                throw new IOException("无法读取图片内容。");
            }
            var reader = readers.next();
            try {
                if (!(png ? "png" : "jpeg").equalsIgnoreCase(reader.getFormatName())) {
                    throw new IOException("文件内容与图片扩展名不符。");
                }
                reader.setInput(input, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width <= 0 || height <= 0 || (long) width * height > MAX_IMAGE_PIXELS) {
                    throw new IOException("图片超过 1600 万像素上限。");
                }
                if (decode) {
                    reader.read(0);
                }
            } catch (IndexOutOfBoundsException | IllegalArgumentException invalid) {
                throw new IOException("无法读取图片内容。", invalid);
            } finally {
                reader.dispose();
            }
        }
        return new ImageData(png ? "png" : "jpg", png ? "image/png" : "image/jpeg", bytes);
    }
}
