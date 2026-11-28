package linknote.ui;

import linknote.ui.CodeCompletion.Language;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CompletionWordsTest {
    @TempDir
    Path directory;

    @Test
    void initializesFromPackagedDefaultsAndPersistsDeletionIncludingAnEmptyVocabulary() throws IOException {
        Path file = directory.resolve("completion_words.json");
        var words = new CompletionWords(file);
        assertNull(words.loadProblem());
        assertTrue(Files.isRegularFile(file));
        assertEquals(73, java.util.Arrays.stream(Language.values()).mapToInt(language -> words.words(language).size()).sum());
        assertEquals(List.of("print"), candidates(words, "python", "pri"));

        words.update(Language.PYTHON, List.of());
        var restarted = new CompletionWords(file);
        assertEquals(List.of(), candidates(restarted, "python", "pri"));
        assertEquals(List.of("std::cout"), candidates(restarted, "cpp", "std::co"));
    }

    @Test
    void previewsDeduplicatedImportAndMakesAcceptedNamesAvailableImmediately() throws IOException {
        Path file = directory.resolve("completion_words.json");
        var words = new CompletionWords(file);
        Path incoming = Files.writeString(directory.resolve("团队词表.json"), """
                {"python":["print","np.linspace","np.linspace",3],
                 "c++":["std::accumulate"],"java":[null,"Math.sqrt"],"rust":["println"],"c":false}
                """);
        byte[] before = Files.readAllBytes(file);
        var plan = words.previewImport(incoming);
        assertEquals(3, plan.additions());
        assertEquals(2, plan.duplicates());
        assertEquals(4, plan.errors().size());
        assertArrayEquals(before, Files.readAllBytes(file));
        assertEquals(List.of(), candidates(words, "python", "np.lin"));

        words.applyImport(plan);
        assertEquals(List.of("np.linspace"), candidates(words, "python", "np.lin"));
        assertEquals(List.of("Math.sqrt"), candidates(words, "java", "Math.sq"));
        assertEquals(List.of("std::accumulate"), candidates(new CompletionWords(file), "cpp", "std::acc"));
    }

    @Test
    void keepsThePreviousFileOnInvalidInputOrConcurrentEdit() throws IOException {
        Path file = directory.resolve("completion_words.json");
        var first = new CompletionWords(file);
        var second = new CompletionWords(file);
        Path broken = Files.writeString(directory.resolve("broken.json"), "{\"c\":[\"printf\"]} {}");
        byte[] before = Files.readAllBytes(file);
        assertThrows(IOException.class, () -> first.previewImport(broken));
        assertArrayEquals(before, Files.readAllBytes(file));

        second.update(Language.PYTHON, List.of("sorted"));
        assertThrows(IOException.class, () -> first.update(Language.PYTHON, List.of("sum")));
        assertEquals(List.of("sorted"), new CompletionWords(file).words(Language.PYTHON));
        assertTrue(first.words(Language.PYTHON).contains("print"));

        Files.writeString(file, "{} ");
        first.reload();
        assertNull(first.loadProblem());
        assertEquals(List.of(), first.words(Language.C));
        Files.writeString(file, "{\"c\":[3]}");
        first.reload();
        assertNotNull(first.loadProblem());
        assertThrows(IOException.class, () -> first.update(Language.C, List.of("printf")));
        assertEquals("{\"c\":[3]}", Files.readString(file));
    }

    private static List<String> candidates(CompletionWords words, String language, String prefix) {
        String markdown = "~~~" + language + "\n" + prefix;
        return new CodeCompletion(words::words).suggest(markdown, markdown.length()).stream()
                .map(CodeCompletion.Candidate::label).toList();
    }
}
