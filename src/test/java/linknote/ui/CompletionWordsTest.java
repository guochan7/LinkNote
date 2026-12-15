package linknote.ui;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CompletionWordsTest {
    @Test void bundledWordsOnly() {
        for (var lang : CodeCompletion.Language.values()) {
            var words = CompletionWords.defaultWords(lang);
            assertEquals(lang == CodeCompletion.Language.OTHER, words.isEmpty());
            assertThrows(UnsupportedOperationException.class, () -> words.add("local"));
        }
    }
}
