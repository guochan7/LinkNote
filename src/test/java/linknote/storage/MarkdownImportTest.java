package linknote.storage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class MarkdownImportTest {
    @TempDir
    Path workspace;

    @Test
    void copiesExternalMarkdownWithPersistentIdentityAndLeavesSourceIntact() throws IOException {
        var repository = vault();
        Path folder = repository.createFolder(repository.root(), "算法");
        Path source = workspace.resolve("排序.md");
        byte[] raw = "\uFEFF---\r\n\r\n要点: 大小顺序\r\n[[缓存]]\r\n".getBytes(StandardCharsets.UTF_8);
        Files.write(source, raw);

        var plan = repository.prepareImport(source, folder);
        Path destination = folder.resolve("排序.md");
        assertEquals(destination, plan.note().path());
        assertTrue(plan.addedFields().contains("id"));
        assertFalse(Files.exists(destination));
        var imported = plan.save().note();

        assertEquals("---\n\n要点: 大小顺序\n[[缓存]]\n", imported.body());
        assertArrayEquals(raw, Files.readAllBytes(source));
        Path moved = folder.resolve("moved.md");
        Files.move(destination, moved);
        assertEquals(imported.id(), new MarkdownNoteRepository(repository.root()).read(moved).id());
        assertTrue(Files.readString(moved).contains(imported.id().toString()));
    }

    @Test
    void registersAnExistingPaperInPlaceAndPreservesForeignFields() throws IOException {
        var repository = vault();
        Path existing = repository.root().resolve("reading.md");
        Files.writeString(existing, """
                ---
                title: 阅读报告
                type: paper
                project: [algorithms, cache]
                paper:
                  authors: [Reader]
                ---
                # 读书笔记
                """);
        var before = repository.read(existing);
        var result = repository.prepareImport(existing, repository.root()).save();
        var after = repository.read(existing);
        assertEquals(before.id(), after.id());
        assertEquals(before.body(), after.body());
        assertEquals(before.isPaper(), after.isPaper());
        assertEquals("阅读报告", after.title());
        assertTrue(after.yaml().contains("project:"));
        assertTrue(after.yaml().contains("algorithms"));
        assertTrue(result.scanBeforeWrite().notes().isEmpty());
        assertEquals(1, repository.scanWorkspace().notes().size());
    }

    @Test
    void retainsManagedUuidAndReportsCopiesWithDuplicateIdentity() throws IOException {
        var repository = vault();
        var sourceVault = new MarkdownNoteRepository(Files.createDirectory(workspace.resolve("source")));
        var managed = sourceVault.createPaper("论文");
        var plan = repository.prepareImport(managed.path(), repository.root());
        var imported = plan.save().note();
        assertEquals(managed.id(), imported.id());
        assertEquals(managed.isPaper(), imported.isPaper());
        assertArrayEquals(Files.readAllBytes(managed.path()), Files.readAllBytes(imported.path()));

        Path other = repository.createFolder(repository.root(), "其他");
        assertTrue(assertThrows(IOException.class, () -> repository.prepareImport(managed.path(), other))
                .getMessage().contains("相同的 UUID"));
        assertFalse(Files.exists(other.resolve(managed.path().getFileName())));
    }

    @Test
    void reportsBrokenYamlAndConflictingFieldsWithoutWriting() throws IOException {
        var repository = vault();
        Path source = workspace.resolve("冲突.md");
        for (String header : new String[]{"title: [未关闭", "schema_version: 1\ntitle: 已有标题\ntype: note",
                "id: legacy-42", "type: article", "title: [数组]"}) {
            String text = "---\n" + header + "\n---\n正文\n";
            Files.writeString(source, text);
            assertThrows(IOException.class, () -> repository.prepareImport(source, repository.root()), header);
            assertEquals(text, Files.readString(source));
            assertFalse(Files.exists(repository.root().resolve(source.getFileName())));
        }
        Files.writeString(repository.root().resolve("bad.md"), "---\ntitle: [bad\n---\n正文");
        var scan = repository.scan();
        assertTrue(scan.notes().isEmpty());
        assertTrue(scan.problems().getFirst().contains("bad.md"));
    }

    @Test
    void rechecksTheSourceAndConflictsAfterPreview() throws IOException {
        var repository = vault();
        Path source = workspace.resolve("incoming.md");
        Files.writeString(source, "最初内容");
        var preview = repository.prepareImport(source, repository.root());
        Files.writeString(source, "外部修改");
        assertThrows(MarkdownNoteRepository.ModifiedNoteException.class, preview::save);
        assertFalse(Files.exists(preview.note().path()));

        var retry = repository.prepareImport(source, repository.root());
        Files.writeString(retry.note().path(), "有人占用了这个文件名");
        assertThrows(IOException.class, retry::save);
        assertEquals("有人占用了这个文件名", Files.readString(retry.note().path()));
    }

    private MarkdownNoteRepository vault() throws IOException {
        return new MarkdownNoteRepository(Files.createDirectory(workspace.resolve("vault")));
    }
}
