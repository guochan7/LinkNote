package linknote.ui;

import com.fasterxml.jackson.databind.json.JsonMapper;
import linknote.ui.CodeCompletion.Language;
import java.io.IOException;
import java.util.*;

final class CompletionWords {
    private static final Map<Language,List<String>> WORDS = load();

    static List<String> defaultWords(Language language) {
        return WORDS.getOrDefault(language,List.of());
    }

    private static Map<Language,List<String>> load() {
        var entries = new EnumMap<Language,List<String>>(Language.class);
        try (var input = CompletionWords.class.getResourceAsStream("/completion/default_words.json")) {
            for (var entry : new JsonMapper().readTree(input).properties()) {
                var language = Language.fromMarker(entry.getKey());
                var words = new LinkedHashSet<String>();
                for (var item : entry.getValue()) {
                    if (!item.isTextual() || !CodeCompletion.validWord(item.asText()) || !words.add(item.asText()))
                        throw new IOException("内置补全词条无效");
                }
                entries.put(language,List.copyOf(words));
            }
            return Map.copyOf(entries);
        } catch (IOException invalid) {
            throw new IllegalStateException("无法加载内置补全词表", invalid);
        }
    }
}
