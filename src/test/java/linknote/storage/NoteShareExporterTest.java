package linknote.storage;

import linknote.ui.MarkdownPreview;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.*;

class NoteShareExporterTest {
    @TempDir
    Path temporary;

    @Test
    void exportsOnlyActualImagesAndPreservesTheSourceAndSharedReferenceDefinitions() throws Exception {
        Path root = Files.createDirectory(temporary.resolve("资料库"));
        Path notes = Files.createDirectory(root.resolve("nested"));
        Path first = picture(root.resolve("assets/folder a/plot.png"), "png", 7, Color.RED);
        Path second = picture(root.resolve("assets/folder b/plot.png"), "png", 9, Color.BLUE);
        Path photo = picture(root.resolve("assets/photo.jpeg"), "jpeg", 4, Color.WHITE);
        picture(root.resolve("assets/unused.png"), "png", 5, Color.WHITE);
        String yaml = "\uFEFF--- \r\nschema_version: 1\r\nid: " + UUID.randomUUID()
                + "\r\ntitle: 实验记录\r\ntype: note\r\n# 原样保留\r\n--- \r\n";
        String body = "上图 ![A](<../assets/folder%20a/plot.png> \"第一张\")\r\n\r\n"
                + "![B][photo]\r\n\r\n[普通链接][photo]\r\n\r\n"
                + "[photo]: <../assets/folder%20b/plot.png> '第二张'\r\n\r\n"
                + "![同一张](../assets/folder%20a/plot.png)\r\n\r\n"
                + "![JPEG](../assets/photo.jpeg)\r\n\r\n"
                + "~~~md\r\n![代码示例](../assets/missing.png)\r\n~~~\r\n\r\n"
                + "行内代码：\u0060![代码示例](../assets/missing.png)\u0060\r\n";
        Path source = Files.writeString(notes.resolve("lab.md"), yaml + body);
        var repository = new MarkdownNoteRepository(root);
        var exporter = exporter(repository);
        Path bundle = temporary.resolve("实验分享.zip");

        assertEquals(3, exporter.export(repository.read(source), bundle).images());
        try (var archive = new ZipFile(bundle.toFile())) {
            assertEquals(List.of("note.md", "assets/image-1.png", "assets/image-2.png", "assets/image-3.jpg"),
                    archive.stream().map(entry -> entry.getName()).toList());
            String copy = new String(archive.getInputStream(archive.getEntry("note.md")).readAllBytes(), StandardCharsets.UTF_8);
            assertEquals("# 实验记录\r\n\r\n" + body
                    .replace("<../assets/folder%20a/plot.png>", "<assets/image-1.png>")
                    .replace("![B][photo]", "![B](assets/image-2.png '第二张')")
                    .replace("![同一张](../assets/folder%20a/plot.png)", "![同一张](assets/image-1.png)")
                    .replace("../assets/photo.jpeg", "assets/image-3.jpg"), copy);
            assertArrayEquals(Files.readAllBytes(first), archive.getInputStream(archive.getEntry("assets/image-1.png")).readAllBytes());
            assertArrayEquals(Files.readAllBytes(second), archive.getInputStream(archive.getEntry("assets/image-2.png")).readAllBytes());
            assertArrayEquals(Files.readAllBytes(photo), archive.getInputStream(archive.getEntry("assets/image-3.jpg")).readAllBytes());
        }
        assertEquals(yaml + body, Files.readString(source));
    }

    @Test
    void keepsAnExistingFormattedTitleAndAddsALiteralTitleToOtherNotesWithoutImages() throws IOException {
        var repository = new MarkdownNoteRepository(temporary);
        var exporter = exporter(repository);
        var note = repository.create("实验");
        String body = "# **实验**\n\n原有正文。\n";
        var saved = repository.save(note, note.title(), body);
        Path bundle = temporary.resolve("reading.zip");
        assertEquals(0, exporter.export(saved, bundle).images());
        try (var archive = new ZipFile(bundle.toFile())) {
            assertEquals(1, archive.size());
            assertEquals(body, new String(archive.getInputStream(archive.getEntry("note.md")).readAllBytes(), StandardCharsets.UTF_8));
        }
        assertNotNull(repository.read(saved.path()).yaml());

        var literal = repository.create("C++ [示例] $变量$");
        exporter.export(literal, bundle);
        try (var archive = new ZipFile(bundle.toFile())) {
            var copy = new String(archive.getInputStream(archive.getEntry("note.md")).readAllBytes(), StandardCharsets.UTF_8);
            assertEquals("# C\\+\\+ \\[示例\\] \\$变量\\$\n", copy);
        }
    }

    @Test
    void importCopiesPortableImagesAndRejectsUnreadableDataBeforeWriting() throws IOException {
        Path root = Files.createDirectory(temporary.resolve("vault"));
        var repository = new MarkdownNoteRepository(root);
        var note = repository.create("实验");
        var attachments = new ImageAttachments(repository.root());
        Path first = picture(temporary.resolve("A/截图[1].png"), "png", 8, Color.RED);
        Path second = picture(temporary.resolve("B/截图[1].png"), "png", 6, Color.BLUE);
        Path photo = picture(temporary.resolve("学校.jpeg"), "jpeg", 5, Color.WHITE);
        String firstLink = attachments.importImage(note.path(), first);
        String secondLink = attachments.importImage(note.path(), second);
        String photoLink = attachments.importImage(note.path(), photo);
        Path corrupt = Files.write(temporary.resolve("fake.png"), new byte[]{1, 2, 3});
        assertThrows(IOException.class, () -> attachments.importImage(note.path(), corrupt));
        assertTrue(firstLink.startsWith("![截图\\[1\\]](assets/"));
        assertNotEquals(firstLink, secondLink);
        var references = new MarkdownPreview().imageReferences(firstLink + "\n" + secondLink + "\n" + photoLink);
        assertEquals(3, references.size());
        assertArrayEquals(Files.readAllBytes(first), attachments.preview(note.path(), references.get(0).destination(), 8_000).bytes());
        assertArrayEquals(Files.readAllBytes(second), attachments.preview(note.path(), references.get(1).destination(), 8_000).bytes());
        assertArrayEquals(Files.readAllBytes(photo), attachments.preview(note.path(), references.get(2).destination(), 8_000).bytes());
        try (var files = Files.list(root.resolve("assets"))) {
            assertEquals(3, files.count());
        }
        assertEquals("", repository.read(note.path()).body());
    }

    @Test
    void failureReportsBadReferencesAndPreservesAnExistingArchive() throws IOException {
        var repository = new MarkdownNoteRepository(temporary);
        var original = repository.create("实验");
        var exporter = exporter(repository);
        Path archive = temporary.resolve("旧分享包.zip");
        exporter.export(original, archive);
        byte[] previous = Files.readAllBytes(archive);
        var changed = repository.save(original, original.title(), """
                ![已删除](assets/missing.png)

                ![绝对地址](file:///D:/temp/picture.png)

                ![越界](assets/%2e%2e/outside.png)
                """);
        var problem = assertThrows(IOException.class, () -> exporter.export(changed, archive));
        assertTrue(problem.getMessage().contains("assets/missing.png"));
        assertTrue(problem.getMessage().contains("file:///D:/temp/picture.png"));
        assertTrue(problem.getMessage().contains("assets/%2e%2e/outside.png"));
        assertArrayEquals(previous, Files.readAllBytes(archive));

        Files.writeString(changed.path(), "外部编辑");
        assertThrows(IOException.class, () -> exporter.export(changed, archive));
        assertArrayEquals(previous, Files.readAllBytes(archive));
        try (var paths = Files.list(temporary)) {
            assertTrue(paths.noneMatch(path -> path.getFileName().toString().startsWith(".linknote-share-")));
        }
    }

    private static NoteShareExporter exporter(MarkdownNoteRepository repository) {
        var markdown = new MarkdownPreview();
        return new NoteShareExporter(repository, markdown::imageReferences, markdown::hasTitleHeading);
    }

    private static Path picture(Path file, String format, int width, Color color) throws IOException {
        Files.createDirectories(file.getParent());
        var bitmap = new BufferedImage(width, 5, BufferedImage.TYPE_INT_RGB);
        bitmap.setRGB(0, 0, color.getRGB());
        assertTrue(ImageIO.write(bitmap, format, file.toFile()));
        return file;
    }
}
