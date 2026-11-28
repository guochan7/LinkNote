package linknote.ui;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import linknote.ui.CodeCompletion.Language;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.charset.CharacterCodingException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

final class CompletionWords {
    private static final int MAX_BYTES = 256 * 1024;
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();
    private static final Map<Language, List<String>> DEFAULTS = readDefaults();
    private final Path path;
    private Map<Language, List<String>> current = DEFAULTS;
    private byte[] loaded;
    private String loadProblem;

    record ImportPlan(Map<Language, List<String>> words, int additions, int duplicates, List<String> errors) { }

    private record Parsed(Map<Language, List<String>> words, int duplicates, List<String> errors) { }

    CompletionWords(Path path) {
        this.path = path.toAbsolutePath().normalize();
        reload();
    }

    Path path() {
        return path;
    }

    String loadProblem() {
        return loadProblem;
    }

    static List<String> defaultWords(Language language) {
        return DEFAULTS.getOrDefault(language, List.of());
    }

    List<String> words(Language language) {
        return current.getOrDefault(language, List.of());
    }

    void reload() {
        try {
            byte[] bytes = diskBytes();
            if (bytes == null) {
                try {
                    write(DEFAULTS, null);
                    return;
                } catch (IOException initialWriteFailure) {
                    bytes = diskBytes();
                    if (bytes == null) {
                        throw initialWriteFailure;
                    }
                }
            }
            var parsed = parse(bytes);
            if (!parsed.errors().isEmpty()) {
                throw new IOException(parsed.errors().getFirst());
            }
            current = parsed.words();
            loaded = bytes;
            loadProblem = null;
        } catch (IOException problem) {
            loadProblem = problem.getMessage();
        }
    }

    void update(Language language, List<String> words) throws IOException {
        var next = new EnumMap<Language, List<String>>(Language.class);
        next.putAll(current);
        next.put(language, List.copyOf(words));
        save(next);
    }

    ImportPlan previewImport(Path file) throws IOException {
        var parsed = parse(readFile(file));
        var merged = new EnumMap<Language, List<String>>(Language.class);
        merged.putAll(current);
        int additions = 0;
        int duplicates = parsed.duplicates();
        for (var entry : parsed.words().entrySet()) {
            var unique = new LinkedHashSet<>(words(entry.getKey()));
            for (String word : entry.getValue()) {
                if (unique.add(word)) {
                    additions++;
                } else {
                    duplicates++;
                }
            }
            merged.put(entry.getKey(), List.copyOf(unique));
        }
        return new ImportPlan(Map.copyOf(merged), additions, duplicates, parsed.errors());
    }

    void applyImport(ImportPlan plan) throws IOException {
        if (plan.additions() > 0) {
            save(plan.words());
        }
    }

    private void save(Map<Language, List<String>> next) throws IOException {
        if (loadProblem != null) {
            throw new IOException("请先修正用户词表，再重新打开设置。");
        }
        write(next, loaded);
    }

    private void write(Map<Language, List<String>> next, byte[] expected) throws IOException {
        var ordered = new LinkedHashMap<String, List<String>>();
        for (Language language : Language.values()) {
            if (language != Language.OTHER && next.containsKey(language)) {
                ordered.put(language.key(), next.get(language));
            }
        }
        byte[] bytes = JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(ordered);
        if (bytes.length > MAX_BYTES) {
            throw new IOException("词表不能超过 256 KiB。");
        }
        Path parent = path.getParent();
        Files.createDirectories(parent);
        Path lockFile = parent.resolve(path.getFileName() + ".lock");
        try (var channel = FileChannel.open(lockFile, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
             var lock = channel.tryLock()) {
            if (lock == null || !Arrays.equals(expected, diskBytes())) {
                throw new IOException("词表正被其他窗口修改，请重新打开设置后重试。");
            }
            Path temporary = Files.createTempFile(parent, ".completion-words-", ".tmp");
            try {
                Files.write(temporary, bytes);
                Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException unavailable) {
                throw new IOException("当前目录无法安全替换词表。", unavailable);
            } finally {
                Files.deleteIfExists(temporary);
            }
        } catch (OverlappingFileLockException busy) {
            throw new IOException("词表正被其他窗口修改，请重新打开设置后重试。", busy);
        }
        current = Map.copyOf(next);
        loaded = bytes;
        loadProblem = null;
    }

    private byte[] diskBytes() throws IOException {
        try {
            return readFile(path);
        } catch (NoSuchFileException absent) {
            return null;
        }
    }

    private static byte[] readFile(Path file) throws IOException {
        try (var input = Files.newInputStream(file)) {
            return readBytes(input);
        }
    }

    private static byte[] readBytes(InputStream input) throws IOException {
        byte[] bytes = input.readNBytes(MAX_BYTES + 1);
        if (bytes.length > MAX_BYTES) {
            throw new IOException("词表不能超过 256 KiB。");
        }
        return bytes;
    }

    private static Parsed parse(byte[] bytes) throws IOException {
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException invalid) {
            throw new IOException("请使用 UTF-8 编码的 JSON 文件。", invalid);
        }
        if (text.startsWith("\uFEFF")) {
            text = text.substring(1);
        }
        JsonNode root;
        try {
            root = JSON.readTree(text);
        } catch (JsonProcessingException malformed) {
            throw new IOException("JSON 格式无效，请检查第 " + malformed.getLocation().getLineNr() + " 行。", malformed);
        }
        if (root == null || !root.isObject()) {
            throw new IOException("词表须为按语言分组的 JSON 对象。");
        }
        var entries = new EnumMap<Language, LinkedHashSet<String>>(Language.class);
        var errors = new ArrayList<String>();
        int duplicates = 0;
        for (var field : root.properties()) {
            String marker = field.getKey();
            Language language = Language.fromMarker(marker);
            if (language == Language.OTHER) {
                errors.add("不支持的语言标记 " + marker);
                continue;
            }
            if (!field.getValue().isArray()) {
                errors.add(marker + " 的候选必须是数组。");
                continue;
            }
            var unique = entries.computeIfAbsent(language, ignored -> new LinkedHashSet<>());
            for (int index = 0; index < field.getValue().size(); index++) {
                var entry = field.getValue().get(index);
                if (!entry.isTextual() || !CodeCompletion.validWord(entry.asText())) {
                    errors.add(marker + " 第 " + (index + 1) + " 项不是有效的补全名称。");
                } else if (!unique.add(entry.asText())) {
                    duplicates++;
                }
            }
        }
        var accepted = new EnumMap<Language, List<String>>(Language.class);
        entries.forEach((language, words) -> accepted.put(language, List.copyOf(words)));
        return new Parsed(Map.copyOf(accepted), duplicates, List.copyOf(errors));
    }

    private static Map<Language, List<String>> readDefaults() {
        try (var input = CompletionWords.class.getResourceAsStream("/completion/default_words.json")) {
            if (input == null) {
                throw new IOException("缺少默认词表。");
            }
            var defaults = parse(readBytes(input));
            if (!defaults.errors().isEmpty() || defaults.duplicates() > 0) {
                throw new IOException("默认词表包含无效或重复条目。");
            }
            return defaults.words();
        } catch (IOException problem) {
            throw new IllegalStateException("无法加载默认代码词表。", problem);
        }
    }
}
