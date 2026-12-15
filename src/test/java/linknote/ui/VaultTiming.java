package linknote.ui;

import linknote.links.LinkIndex;
import linknote.links.NoteCatalog;
import linknote.model.Note;
import linknote.search.NoteSearch;
import linknote.storage.MarkdownNoteRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Locale;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Opt-in component timings. Run using mvn -Dtest=VaultTiming test. */
class VaultTiming {
    @Test
    void timeSyntheticVault(@TempDir Path folder) throws Exception {
        var repo = new MarkdownNoteRepository(folder);
        String content = "Each block contains 16 rows and 8 columns of synthetic data.\n\n".repeat(330);
        for (int i = 0; i < 100; i++) {
            var note = repo.create("sample-" + i);
            repo.save(note, note.title(), content + "[[sample-" + (i + 1) % 100 + "]]\nmarker-" + i);
        }
        System.out.println("Bytes per note " + java.nio.file.Files.size(repo.scanWorkspace().notes().getFirst().path()));
        for (int i = 0; i < 3; i++) {
            long start = System.nanoTime();
            var markdown = new MarkdownPreview();
            var opened = new MarkdownNoteRepository(folder);
            var scan = opened.scanWorkspace();
            var notes = scan.notes();
            var index = new LinkIndex(new NoteCatalog(opened.root(), notes), notes, markdown::wikiReferences);
            long loaded = System.nanoTime();
            assertTrue(scan.problems().isEmpty());
            assertEquals(100, notes.size());
            var results = NoteSearch.find(notes, "marker-99");
            long searched = System.nanoTime();
            assertEquals(1, results.size());
            var note = results.getFirst().note();
            var saved = opened.save(note, note.title(), note.body() + "\nchange");
            var changed = notes.stream().map(n -> n.id().equals(saved.id()) ? saved : n).toList();
            var updated = new LinkIndex(new NoteCatalog(opened.root(), changed), changed, markdown::wikiReferences);
            long written = System.nanoTime();
            assertEquals(100, index.edges().size());
            var ids = changed.stream().map(Note::id).toList();
            var positions = GraphLayout.calculate(ids, Set.copyOf(updated.edges()), GraphLayout.Bounds.forCount(ids.size()));
            long laidOut = System.nanoTime();
            assertEquals(100, positions.size());
            assertEquals(saved.body(), opened.read(saved.path()).body());
            System.out.printf(Locale.ROOT, "Round %d ms: open %.1f, search %.1f, save+index %.1f, layout %.1f%n",
                    i + 1, (loaded - start) / 1e6, (searched - loaded) / 1e6,
                    (written - searched) / 1e6, (laidOut - written) / 1e6);
        }
    }
}
