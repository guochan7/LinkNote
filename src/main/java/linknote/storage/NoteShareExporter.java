package linknote.storage;

import linknote.model.MarkdownImageReference;
import linknote.model.Note;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public final class NoteShareExporter {
    private final MarkdownNoteRepository repository;
    private final ImageAttachments attachments;
    private final Function<String, List<MarkdownImageReference>> parseImages;
    private final BiPredicate<String, String> hasTitleHeading;

    public record Result(Path file, int images) { }

    private record ArchiveImage(String entry, byte[] bytes) { }
    private record Replacement(MarkdownImageReference reference, String path) { }

    public NoteShareExporter(MarkdownNoteRepository repository, Function<String, List<MarkdownImageReference>> parseImages,
                             BiPredicate<String, String> hasTitleHeading) {
        this.repository = repository;
        this.attachments = new ImageAttachments(repository.root());
        this.parseImages = parseImages;
        this.hasTitleHeading = hasTitleHeading;
    }

    public Result export(Note saved, Path destination) throws IOException {
        Path output = checkDestination(destination);
        byte[] snapshot = repository.snapshotBytes(saved.path(), saved.fingerprint());
        var images = new LinkedHashMap<Path, ArchiveImage>();
        var replacements = new ArrayList<Replacement>();
        var problems = new LinkedHashSet<String>();
        int remaining = ImageAttachments.MAX_PREVIEW_BYTES;
        for (var reference : parseImages.apply(saved.body())) {
            try {
                Path imagePath = attachments.resolve(saved.path(), reference.destination());
                ArchiveImage image = images.get(imagePath);
                if (image == null) {
                    var data = attachments.readForShare(imagePath, remaining);
                    image = new ArchiveImage("assets/image-" + (images.size() + 1) + "." + data.extension(), data.bytes());
                    images.put(imagePath, image);
                }
                if (image.bytes().length > remaining) {
                    throw new IOException("图片超出 8 MiB 的预览与分享上限。");
                }
                remaining -= image.bytes().length;
                replacements.add(new Replacement(reference, image.entry()));
            } catch (IOException invalid) {
                String location = reference.destination().isBlank() ? "空路径或未定义的图片引用" : reference.destination();
                if (location.length() > 160) {
                    location = location.substring(0, 160) + "…";
                }
                problems.add(location + " · " + invalid.getMessage());
            }
        }
        if (!problems.isEmpty()) {
            String list = String.join("\n", problems.stream().limit(12).toList());
            throw new IOException("请修正以下图片后再导出。\n\n" + list
                    + (problems.size() > 12 ? "\n另有 " + (problems.size() - 12) + " 项。" : ""));
        }
        String title = saved.title().replaceAll("\\R+", " ").strip();
        String heading = hasTitleHeading.test(saved.body(), title) ? "" : "# " + title.replaceAll("\\p{Punct}", "\\\\$0");
        byte[] copy = readingCopy(snapshot, saved.body(), heading, replacements);
        Path temporary = Files.createTempFile(output.getParent(), ".linknote-share-", ".tmp");
        try {
            try (var zip = new ZipOutputStream(Files.newOutputStream(temporary), StandardCharsets.UTF_8)) {
                writeEntry(zip, "note.md", copy);
                for (var image : images.values()) {
                    writeEntry(zip, image.entry(), image.bytes());
                }
            }
            repository.snapshotBytes(saved.path(), saved.fingerprint());
            publish(temporary, output);
            return new Result(output, images.size());
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static Path checkDestination(Path chosen) throws IOException {
        Path normalized = chosen.toAbsolutePath().normalize();
        if (normalized.getParent() == null || !normalized.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".zip")) {
            throw new IOException("请选择 ZIP 文件作为分享包。");
        }
        Path output = normalized.getParent().toRealPath().resolve(normalized.getFileName());
        if (Files.exists(output, LinkOption.NOFOLLOW_LINKS) && !Files.isRegularFile(output, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("请选择普通文件作为分享包目标。");
        }
        return output;
    }

    private static byte[] readingCopy(byte[] snapshot, String body, String heading, List<Replacement> replacements)
            throws IOException {
        String raw = new String(snapshot, StandardCharsets.UTF_8);
        String normalized = MarkdownNoteRepository.normalizedText(raw);
        if (!normalized.endsWith(body)) {
            throw new IOException("无法定位已保存的 Markdown 正文。");
        }
        int bodyOffset = normalized.length() - body.length();
        // Translate the parser's LF offsets back to the original file before dropping its YAML header.
        var rawOffsets = new int[normalized.length() + 1];
        int rawIndex = raw.startsWith("\uFEFF") ? 1 : 0;
        for (int index = 0; index < normalized.length(); index++) {
            rawOffsets[index] = rawIndex;
            if (raw.charAt(rawIndex++) == '\r' && rawIndex < raw.length() && raw.charAt(rawIndex) == '\n') {
                rawIndex++;
            }
        }
        rawOffsets[normalized.length()] = rawIndex;
        int rawBodyStart = rawOffsets[bodyOffset];
        var copy = new StringBuilder(raw.substring(rawBodyStart));
        replacements.sort(Comparator.comparingInt((Replacement replacement) -> replacement.reference().start()).reversed());
        int nextStart = body.length();
        for (var replacement : replacements) {
            var reference = replacement.reference();
            if (reference.start() < 0 || reference.end() > nextStart || reference.end() < reference.start()) {
                throw new IOException("无法定位要改写的图片地址。");
            }
            copy.replace(rawOffsets[bodyOffset + reference.start()] - rawBodyStart,
                    rawOffsets[bodyOffset + reference.end()] - rawBodyStart,
                    reference.withDestination(replacement.path()));
            nextStart = reference.start();
        }
        if (!heading.isEmpty()) {
            int firstLineBreak = raw.indexOf('\n');
            String newline = firstLineBreak > 0 && raw.charAt(firstLineBreak - 1) == '\r' ? "\r\n" : "\n";
            copy.insert(0, heading + (copy.isEmpty() ? newline : newline + newline));
        }
        return MarkdownNoteRepository.encodeRaw(copy.toString());
    }

    private static void writeEntry(ZipOutputStream zip, String name, byte[] bytes) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(bytes);
        zip.closeEntry();
    }

    private static void publish(Path temporary, Path output) throws IOException {
        try {
            Files.move(temporary, output, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException unsupported) {
            if (!Files.notExists(output, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("该目录无法安全替换已有分享包，请选择新的文件名。", unsupported);
            }
            Files.move(temporary, output);
        }
    }
}
