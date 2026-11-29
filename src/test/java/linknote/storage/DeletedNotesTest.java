package linknote.storage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class DeletedNotesTest {
    @TempDir
    Path vault;

    @Test
    void retainsRecoveryCopyWhenTheOriginalPathOrIdentityIsInUse() throws IOException {
        var repository = new MarkdownNoteRepository(vault);
        var folder = repository.createFolder(repository.root(), "Paper notes");
        var note = repository.create(folder, "example", true);
        var recovery = new DeletedNotes(repository);
        recovery.moveToRecovery(note);
        var entry = recovery.list().getFirst();
        assertFalse(repository.scan().ids().contains(note.id()));

        Files.writeString(note.path(), "外部创建的新文件");
        assertThrows(IOException.class, () -> recovery.restore(entry));
        assertEquals("外部创建的新文件", Files.readString(note.path()));
        Files.delete(note.path());

        Path duplicate = repository.root().resolve("duplicate.md");
        Files.copy(entry.operation().resolve(entry.relativePath()), duplicate);
        assertThrows(IOException.class, () -> recovery.restore(entry));
        assertEquals(entry, recovery.list().getFirst());
        Files.delete(duplicate);

        var restored = recovery.restore(entry);
        assertEquals(note, restored);
        assertEquals(note, repository.read(note.path()));
        assertTrue(recovery.list().isEmpty());
    }

    @Test
    void leavesExternallyEditedFileInPlaceAndRejectsReservedFolders() throws IOException {
        var repository = new MarkdownNoteRepository(vault);
        var note = repository.create("example");
        Files.writeString(note.path(), "外部改动");
        var recovery = new DeletedNotes(repository);
        assertThrows(MarkdownNoteRepository.ModifiedNoteException.class, () -> recovery.moveToRecovery(note));
        assertTrue(recovery.list().isEmpty());
        assertEquals("外部改动", Files.readString(note.path()));
        assertThrows(IOException.class, () -> repository.createFolder(repository.root(), ".."));
        assertThrows(IOException.class, () -> repository.createFolder(repository.root(), "assets"));
        assertThrows(IOException.class, () -> repository.createFolder(repository.root(), ".linknote"));
    }
}
