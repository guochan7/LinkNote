package linknote.storage;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;

/** Child process used to stop after the first journaled write without completing or rolling back. */
public final class RenameInterruption {
    public static void main(String[] args) throws Exception {
        var repository = new MarkdownNoteRepository(Path.of(args[0]));
        var source = repository.read(repository.root().resolve("refs/source.md"));
        var target = repository.read(repository.root().resolve("papers/paper.md"));
        var draft = new RenameJournal.Change(source.path(), source.path(), source.fingerprint(),
                "[[./papers/next]]".getBytes(StandardCharsets.UTF_8));
        var rename = new RenameJournal.Change(target.path(), target.path().resolveSibling("next.md"),
                target.fingerprint(), repository.renameContents(target, "next", target.body()));
        var journal = RenameJournal.begin(repository, List.of(draft, rename));
        journal.apply(0, draft.contents());
        Runtime.getRuntime().halt(0);
    }
}
