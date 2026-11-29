package linknote.storage;

import linknote.model.Note;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** Stores deleted Markdown under a unique directory, retaining its path within the vault. */
public final class DeletedNotes {
    private final MarkdownNoteRepository repository;

    public DeletedNotes(MarkdownNoteRepository repository) {
        this.repository = repository;
    }

    public record Entry(Path operation, Path relativePath) {
        @Override
        public String toString() {
            return relativePath + " · " + operation.getFileName().toString().substring(0, 8);
        }
    }

    public void moveToRecovery(Note note) throws IOException {
        Path source = repository.targetNotePath(note.path());
        repository.snapshotBytes(source, note.fingerprint());
        Path operation = Files.createDirectory(repository.internalDirectory("recovery", true)
                .resolve(UUID.randomUUID().toString()));
        Path backup = operation.resolve(repository.root().relativize(source));
        Files.createDirectories(backup.getParent());
        repository.snapshotBytes(source, note.fingerprint());
        Files.move(source, backup);
    }

    public List<Entry> list() throws IOException {
        Path recovery = repository.internalDirectory("recovery", false);
        if (Files.notExists(recovery, LinkOption.NOFOLLOW_LINKS)) {
            return List.of();
        }
        List<Entry> entries = new ArrayList<>();
        try (var directories = Files.list(recovery)) {
            for (Path operation : directories.filter(path -> Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS))
                    .filter(path -> isOperationId(path.getFileName().toString())).toList()) {
                try (var files = Files.walk(operation)) {
                    for (Path backup : files.filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
                            .filter(path -> path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".md")).toList()) {
                        entries.add(new Entry(operation, operation.relativize(backup)));
                    }
                }
            }
        } catch (UncheckedIOException failure) {
            throw failure.getCause();
        }
        return entries.stream().sorted(Comparator.comparing(Entry::relativePath).thenComparing(Entry::operation)).toList();
    }

    public Note restore(Entry entry) throws IOException {
        Path recovery = repository.internalDirectory("recovery", false);
        Path operation = entry.operation();
        Path relative = entry.relativePath();
        if (!recovery.equals(operation.getParent()) || !isOperationId(operation.getFileName().toString())
                || relative.getRoot() != null || !relative.equals(relative.normalize()) || relative.startsWith("..")) {
            throw new IOException("请选择有效的恢复副本。");
        }
        Path backup = operation.resolve(relative);
        if (!Files.isRegularFile(backup, LinkOption.NOFOLLOW_LINKS) || !backup.equals(backup.toRealPath())) {
            throw new IOException("恢复副本不可用。");
        }
        Path destination = repository.targetNotePath(repository.root().resolve(relative));
        MarkdownNoteRepository.requireVacant(destination);
        Note restored = MarkdownNoteRepository.decode(destination, MarkdownNoteRepository.readBytes(backup));
        if (repository.scan().ids().contains(restored.id())) {
            throw new IOException("笔记库已有相同 UUID 的笔记，恢复副本已保留。");
        }
        Files.move(backup, destination);
        return restored;
    }

    private static boolean isOperationId(String name) {
        return name.matches("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}");
    }
}
