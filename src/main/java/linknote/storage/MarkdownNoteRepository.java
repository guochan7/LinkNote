package linknote.storage;

import linknote.model.Note;
import linknote.model.PaperData;
import linknote.model.PaperSource;
import org.snakeyaml.engine.v2.api.Dump;
import org.snakeyaml.engine.v2.api.DumpSettings;
import org.snakeyaml.engine.v2.api.Load;
import org.snakeyaml.engine.v2.api.LoadSettings;
import org.snakeyaml.engine.v2.exceptions.YamlEngineException;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

public final class MarkdownNoteRepository {
    private static final int MAX_NOTE_BYTES = 2 * 1024 * 1024;
    private static final Pattern FRONT_MATTER =
            Pattern.compile("\\A---[ \\t]*\\n(.*?)^---[ \\t]*(?:\\n|\\z)",
                    Pattern.MULTILINE | Pattern.DOTALL);
    private static final Pattern SCHEMA_MARKER = Pattern.compile("(?m)^schema_version\\s*:");
    private static final Pattern OPENING_DELIMITER = Pattern.compile("\\A---[ \\t]*\\n");
    private static final Pattern YAML_FIELD = Pattern.compile(
            "(?:[ \\t]*#[^\\n]*\\n)*[ \\t]*(?:[\\p{L}\\p{N}_-][\\p{L}\\p{N}_ .-]*|\"[^\"\\n]+\"|'[^'\\n]+')[ \\t]*:(?:\\s|$)");
    private static final Pattern RENAME_STEM = Pattern.compile("[a-zA-Z0-9][a-zA-Z0-9_-]{0,79}");
    private static final Pattern UNSAFE_FILENAME = Pattern.compile("[\\\\/:*?\"<>|]");
    private static final Pattern WINDOWS_DEVICE =
            Pattern.compile("(?i)^(CON|PRN|AUX|NUL|COM[0-9¹²³]|LPT[0-9¹²³])(?:\\..*)?$");
    private static final LoadSettings YAML_SETTINGS = LoadSettings.builder()
            .setAllowDuplicateKeys(false)
            .setMaxAliasesForCollections(0)
            .setCodePointLimit(65_536)
            .build();
    public static final Comparator<Note> NOTE_ORDER =
            Comparator.comparing(Note::title).thenComparing(note -> note.path().toString());
    private final Path root;
    private final boolean entireVault;

    public MarkdownNoteRepository(Path directory) throws IOException {
        this(directory, true);
    }

    public static MarkdownNoteRepository singleFolder(Path directory) throws IOException {
        return new MarkdownNoteRepository(directory, false);
    }

    private MarkdownNoteRepository(Path directory, boolean entireVault) throws IOException {
        root = directory.toRealPath();
        if (!Files.isDirectory(root) || internalPath(root)) {
            throw new IOException("请选择一个笔记目录。");
        }
        this.entireVault = entireVault;
    }

    public boolean includesSubfolders() {
        return entireVault;
    }

    public ScanResult scanWorkspace() throws IOException {
        return scanWorkspace(null);
    }

    private ScanResult scanWorkspace(Path skipped) throws IOException {
        return scan(entireVault ? Integer.MAX_VALUE : 1, skipped);
    }

    public Path root() {
        return root;
    }

    public record ScanResult(List<Note> notes, List<String> problems, List<Path> folders, Set<UUID> ids) {
    }

    public ScanResult scanFolder() throws IOException {
        return scan(1, null);
    }

    public ScanResult scan() throws IOException {
        return scan(Integer.MAX_VALUE, null);
    }

    private ScanResult scan(int depth, Path skipped) throws IOException {
        List<Note> notes = new ArrayList<>();
        List<String> problems = new ArrayList<>();
        List<Path> folders = new ArrayList<>();
        Files.walkFileTree(root, Set.of(), depth, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path directory, BasicFileAttributes attributes) {
                if (!directory.equals(root) && excludedVaultPath(directory)) {
                    return FileVisitResult.SKIP_SUBTREE;
                }
                folders.add(directory);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
                if (!file.equals(skipped) && attributes.isRegularFile() && isNotePath(file)) {
                    try {
                        notes.add(read(file));
                    } catch (IOException exception) {
                        problems.add(root.relativize(file) + " · " + exception.getMessage());
                    }
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException exception) {
                if (!excludedVaultPath(file)) {
                    problems.add(root.relativize(file) + " · 无法读取");
                }
                return FileVisitResult.CONTINUE;
            }
        });

        Map<UUID, Integer> counts = new HashMap<>();
        notes.forEach(note -> counts.merge(note.id(), 1, Integer::sum));
        List<Note> validNotes = new ArrayList<>();
        for (Note note : notes) {
            if (counts.get(note.id()) == 1) {
                validNotes.add(note);
            } else {
                problems.add(root.relativize(note.path()) + " · UUID 重复");
            }
        }
        validNotes.sort(NOTE_ORDER);
        return new ScanResult(List.copyOf(validNotes), List.copyOf(problems), folders.stream().sorted().toList(),
                Set.copyOf(counts.keySet()));
    }

    public Note read(Path file) throws IOException {
        Path path = checkedNotePath(file);
        return decode(path, readBytes(path));
    }

    public record ImportResult(Note note, ScanResult scanBeforeWrite) { }

    public final class ImportPlan {
        private final Path source;
        private final String sourceFingerprint;
        private final Note note;
        private final byte[] contents;
        private final List<String> addedFields;

        private ImportPlan(Note source, Note note, byte[] contents, List<String> addedFields) {
            this.source = source.path();
            this.sourceFingerprint = source.fingerprint();
            this.note = note;
            this.contents = contents;
            this.addedFields = List.copyOf(addedFields);
        }

        public Path source() { return source; }
        public Note note() { return note; }
        public List<String> addedFields() { return addedFields; }

        public ImportResult save() throws IOException {
            if (!Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS) || !source.equals(source.toRealPath())) {
                throw new ModifiedNoteException(source);
            }
            assertUnchanged(source, sourceFingerprint);
            var scan = checkImportDestination(source, note);
            if (source.equals(note.path())) {
                replaceContents(source, sourceFingerprint, contents);
            } else {
                assertUnchanged(source, sourceFingerprint);
                publishContents(note.path(), contents);
            }
            return new ImportResult(note, scan);
        }
    }

    public ImportPlan prepareImport(Path file, Path directory) throws IOException {
        Path source = file.toRealPath();
        if (source.getFileName() == null || !source.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".md")
                || !Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS) || internalPath(source)) {
            throw new IOException("请选择要导入的 Markdown 文件。");
        }
        boolean inPlace = source.startsWith(root);
        if (inPlace && !entireVault && !source.getParent().equals(root)) {
            throw new IOException("请先打开包含该文件的整库目录，再为子目录中的笔记补齐字段。");
        }
        Path destination = targetNotePath(inPlace ? source : checkedDirectory(directory).resolve(source.getFileName()));
        byte[] bytes = readBytes(source);
        Note original = decode(source, bytes);
        Map<String, Object> fields = original.yaml() == null ? new LinkedHashMap<>() : metadata(original.yaml());
        var addedFields = new ArrayList<String>();
        boolean managed = fields.containsKey("schema_version");
        if (!managed) {
            UUID id = inPlace ? original.id() : UUID.randomUUID();
            if (fields.containsKey("id")) {
                id = readId(fields.get("id"));
            }
            if (fields.containsKey("type") && !supportedType(fields.get("type"))) {
                throw new IOException("原有 type 字段与 LinkNote 的笔记类型冲突，请先检查其含义。");
            }
            if (fields.containsKey("title") && (!(fields.get("title") instanceof String title) || title.isBlank())) {
                throw new IOException("原有 title 字段必须是非空文字。");
            }
            var defaults = newNoteFields(id, validTitle(original.title()));
            for (var entry : defaults.entrySet()) {
                if (!fields.containsKey(entry.getKey())) {
                    fields.put(entry.getKey(), entry.getValue());
                    addedFields.add(entry.getKey());
                }
            }
            bytes = encode(fields, original.body());
        }
        var imported = decode(destination, bytes);
        checkImportDestination(source, imported);
        if (inPlace && managed) {
            throw new IOException("该文件已经是当前库里具有固定 UUID 的笔记。");
        }
        return new ImportPlan(original, imported, bytes, addedFields);
    }

    private ScanResult checkImportDestination(Path source, Note note) throws IOException {
        boolean inPlace = source.equals(note.path());
        targetNotePath(note.path());
        var scan = scanWorkspace(inPlace ? source : null);
        if (scan.ids().contains(note.id())) {
            throw new IOException("笔记库已有相同的 UUID（" + note.id() + "）。请先确认哪篇笔记保留这个编号。");
        }
        if (!inPlace) {
            requireVacant(note.path());
        }
        return scan;
    }

    public Note create(String rawTitle) throws IOException {
        return create(root, rawTitle, false);
    }

    public Note createPaper(String rawTitle) throws IOException {
        return create(root, rawTitle, true);
    }

    public Note create(Path directory, String rawTitle, boolean paper) throws IOException {
        String title = validTitle(rawTitle);
        var fields = newNoteFields(UUID.randomUUID(), title);
        String body = "";
        if (paper) {
            fields.put("type", "paper");
            fields.put("paper", PaperYaml.write(null, null, PaperData.EMPTY));
            body = """
                    # %s

                    ## 阅读材料

                    在此粘贴摘要或正文摘录。

                    ## 阅读笔记

                    在此记录个人理解与问题。

                    ## 关联笔记
                    """.formatted(title);
        }
        return publishNewNote(checkedDirectory(directory), title, encode(fields, body));
    }

    public Note saveDraftCopy(Note original, String body, PaperData paper) throws IOException {
        String title = validTitle(original.title().codePointCount(0, original.title().length()) > 116
                ? original.title().substring(0, original.title().offsetByCodePoints(0, 116)) + "（副本）"
                : original.title() + "（副本）");
        var fields = original.yaml() != null
                ? metadata(original.yaml()) : new LinkedHashMap<String, Object>();
        fields.putAll(newNoteFields(UUID.randomUUID(), title));
        if (paper != null) {
            fields.put("type", "paper");
            fields.put("paper", PaperYaml.write(fields.get("paper"), original.paper(), paper));
        }
        return publishNewNote(checkedDirectory(original.path().getParent()), title, encode(fields, body));
    }

    private Note publishNewNote(Path directory, String title, byte[] bytes) throws IOException {
        String stem = UNSAFE_FILENAME.matcher(title).replaceAll("_");
        // Leave room for both a numeric suffix and the extension.
        stem = stem.substring(0, stem.offsetByCodePoints(0, Math.min(65, stem.codePointCount(0, stem.length()))))
                .replaceFirst("[. ]+$", "");
        if (stem.isEmpty() || WINDOWS_DEVICE.matcher(stem).matches()) {
            stem = "note_" + stem;
        }
        // Validate before publishing the file, using the same parser as read().
        Note created = decode(directory.resolve(stem + ".md"), bytes);
        Path temporaryFile = Files.createTempFile(directory, ".linknote-save-", ".tmp");
        try {
            Files.write(temporaryFile, bytes);
            for (int suffix = 1; suffix <= 1000; suffix++) {
                Path path = directory.resolve(stem + (suffix == 1 ? "" : "-" + suffix) + ".md");
                try {
                    Files.move(temporaryFile, path);
                    return new Note(created.id(), created.title(), path, created.yaml(), created.body(),
                            created.fingerprint(), created.paper());
                } catch (FileAlreadyExistsException ignored) {
                    // Leave existing files intact, including those created by another process.
                }
            }
            throw new IOException("找不到可用的文件名，请换一个标题。");
        } finally {
            Files.deleteIfExists(temporaryFile);
        }
    }

    public Note save(Note original, String rawTitle, String newBody) throws IOException {
        return save(original, rawTitle, newBody, original.paper());
    }

    public Note save(Note original, String rawTitle, String newBody, PaperData paper) throws IOException {
        return save(original, rawTitle, newBody, paper, List.of(), null);
    }

    public Note savePaperExtraction(Note original, String body, PaperData paper, List<PaperSource> sources)
            throws IOException {
        if (!original.isPaper() || sources.isEmpty()) {
            throw new IOException("请选择需要在当前 Paper 保存的字段。");
        }
        return save(original, original.title(), body, paper, List.copyOf(sources), null);
    }

    public List<PaperSource> paperSources(Note note) throws IOException {
        return note.isPaper() ? PaperYaml.readSources(metadata(note.yaml()).get("paper")) : List.of();
    }

    public Note verifyPaperSource(Note original, PaperSource source) throws IOException {
        if (!original.isPaper()) {
            throw new IOException("请先打开一篇 Paper。");
        }
        return save(original, original.title(), original.body(), original.paper(), List.of(), source);
    }

    private Note save(Note original, String rawTitle, String newBody, PaperData paper, List<PaperSource> extracted,
                      PaperSource verification) throws IOException {
        if (original.isPaper() != (paper != null)) {
            throw new IOException("保存时不能更改笔记类型。");
        }
        String title = rawTitle.equals(original.title()) ? rawTitle : validTitle(rawTitle);
        if (Files.notExists(targetNotePath(original.path()), LinkOption.NOFOLLOW_LINKS)) {
            throw new ModifiedNoteException(original.path());
        }
        Path path = checkedNotePath(original.path());
        assertUnchanged(path, original.fingerprint());
        byte[] bytes;
        if (original.yaml() == null && original.title().equals(title)) {
            bytes = encode(null, newBody);
        } else {
            var fields = original.yaml() == null ? newNoteFields(original.id(), title) : metadata(original.yaml());
            fields.put("title", title);
            if (!java.util.Objects.equals(original.paper(), paper) || !extracted.isEmpty() || verification != null) {
                var paperFields = PaperYaml.write(fields.get("paper"), original.paper(), paper);
                if (!extracted.isEmpty()) {
                    PaperYaml.acceptSources(paperFields, extracted);
                }
                if (verification != null) {
                    PaperYaml.verifySource(paperFields, verification);
                }
                fields.put("paper", paperFields);
            }
            if (fields.containsKey("schema_version")) {
                fields.put("updated_at", OffsetDateTime.now().toString());
            }
            bytes = encode(fields, newBody);
        }
        Note saved = decode(path, bytes);
        replaceContents(path, original.fingerprint(), bytes);
        return saved;
    }

    Path renameDestination(Note original, String rawStem) throws IOException {
        String oldName = original.path().getFileName().toString();
        String oldStem = oldName.substring(0, oldName.length() - 3);
        String stem = rawStem.strip();
        if (rawStem.equals(oldStem) || stem.equals(oldStem)) {
            return original.path();
        }
        if (!RENAME_STEM.matcher(stem).matches() || WINDOWS_DEVICE.matcher(stem).matches()) {
            throw new IOException("新文件名须以英文字母或数字开头，最多 80 个字符，可使用字母、数字、短横线和下划线。");
        }
        String newName = stem + ".md";
        if (oldName.equalsIgnoreCase(newName)) {
            throw new IOException("暂不支持只改变文件名大小写。请使用不同的文件名。");
        }
        Path destination = targetNotePath(original.path().resolveSibling(newName));
        requireVacant(destination);
        return destination;
    }

    byte[] renameContents(Note note, String title, String body) throws IOException {
        var fields = note.yaml() == null ? newNoteFields(note.id(), title) : metadata(note.yaml());
        if (!fields.containsKey("schema_version")) {
            var conflicts = new ArrayList<String>();
            if (fields.containsKey("id")
                    && !(fields.get("id") instanceof String id && note.id().toString().equalsIgnoreCase(id))) {
                conflicts.add("id");
            }
            if (fields.containsKey("type") && !supportedType(fields.get("type"))) {
                conflicts.add("type");
            }
            if (!conflicts.isEmpty()) {
                throw new IOException("外部 Markdown 的 YAML 字段与 LinkNote 格式冲突："
                        + String.join("、", conflicts) + "。原文件及字段已保留，请先处理字段冲突。");
            }
            newNoteFields(note.id(), title).forEach(fields::putIfAbsent);
        }
        fields.put("title", title);
        fields.put("updated_at", OffsetDateTime.now().toString());
        return encode(fields, body);
    }

    byte[] snapshotBytes(Path path, String expected) throws IOException {
        byte[] bytes = readBytes(checkedNotePath(path));
        if (!fingerprint(bytes).equals(expected)) {
            throw new ModifiedNoteException(path);
        }
        return bytes;
    }

    void replaceContents(Path path, String expected, byte[] bytes) throws IOException {
        Path temporaryFile = Files.createTempFile(path.getParent(), ".linknote-save-", ".tmp");
        try {
            Files.write(temporaryFile, bytes);
            assertUnchanged(checkedNotePath(path), expected);
            Files.move(temporaryFile, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException exception) {
            throw new IOException("该目录不支持安全替换。草稿仍在编辑区，请改用支持的本地目录。", exception);
        } finally {
            Files.deleteIfExists(temporaryFile);
        }
    }

    void publishContents(Path path, byte[] bytes) throws IOException {
        Path temporaryFile = Files.createTempFile(path.getParent(), ".linknote-save-", ".tmp");
        try {
            Files.write(temporaryFile, bytes);
            Files.move(temporaryFile, path);
        } finally {
            Files.deleteIfExists(temporaryFile);
        }
    }

    void deleteUnchanged(Path path, String expected) throws IOException {
        Path checked = checkedNotePath(path);
        assertUnchanged(checked, expected);
        Files.delete(checked);
    }

    static void requireVacant(Path path) throws IOException {
        if (!Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) {
            throw new FileAlreadyExistsException("目标文件名已占用或无法确认：" + path.getFileName());
        }
    }

    private Path checkedNotePath(Path file) throws IOException {
        Path normalized = file.toAbsolutePath().normalize();
        if (!normalized.startsWith(root) || !isNotePath(normalized)
                || !Files.isRegularFile(normalized, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("该文件已失效或不属于当前笔记目录。");
        }
        Path real = normalized.toRealPath();
        if (!real.startsWith(root) || !isNotePath(real)) {
            throw new IOException("该文件已失效或不属于当前笔记目录。");
        }
        return real;
    }

    Path targetNotePath(Path file) throws IOException {
        Path path = file.toAbsolutePath().normalize();
        if (!path.startsWith(root) || path.equals(root) || !isNotePath(path)) {
            throw new IOException("目标不是笔记库内的 Markdown 文件。");
        }
        return checkedDirectory(path.getParent()).resolve(path.getFileName());
    }

    private Path checkedDirectory(Path directory) throws IOException {
        Path path = directory.toAbsolutePath().normalize();
        if (!path.startsWith(root) || excludedVaultPath(path) || !Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)
                || !path.equals(path.toRealPath())) {
            throw new IOException("请选择笔记库内的有效文件夹。");
        }
        return path;
    }

    public Path createFolder(Path parent, String name) throws IOException {
        String leaf = validTitle(name);
        if (leaf.equalsIgnoreCase(".linknote") || leaf.endsWith(".") || UNSAFE_FILENAME.matcher(leaf).find()
                || WINDOWS_DEVICE.matcher(leaf).matches()) {
            throw new IOException("请输入可用的文件夹名称。");
        }
        Path folder = checkedDirectory(parent).resolve(leaf);
        if (excludedVaultPath(folder)) {
            throw new IOException("该名称由 LinkNote 保留，请换一个文件夹名称。");
        }
        return Files.createDirectory(folder);
    }

    Path internalDirectory(String name, boolean create) throws IOException {
        Path internal = root.resolve(".linknote");
        Path child = internal.resolve(name);
        for (Path directory : List.of(internal, child)) {
            if (create && Files.notExists(directory, LinkOption.NOFOLLOW_LINKS)) {
                try {
                    Files.createDirectory(directory);
                } catch (FileAlreadyExistsException occupied) {
                    if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
                        throw occupied;
                    }
                }
            }
            if (!Files.notExists(directory, LinkOption.NOFOLLOW_LINKS)
                    && (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS) || !directory.equals(directory.toRealPath()))) {
                throw new IOException("LinkNote 恢复目录不可用：" + directory);
            }
        }
        return child;
    }

    private boolean internalPath(Path file) {
        for (Path part : file) {
            if (part.toString().equalsIgnoreCase(".linknote")) {
                return true;
            }
        }
        return false;
    }

    private boolean isNotePath(Path file) {
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        return name.endsWith(".md") && !name.startsWith(".linknote-save-") && !excludedVaultPath(file);
    }

    private boolean excludedVaultPath(Path path) {
        Path relative = root.relativize(path);
        return internalPath(path) || (relative.getNameCount() > 0 && "assets".equalsIgnoreCase(relative.getName(0).toString()));
    }

    static String validTitle(String rawTitle) throws IOException {
        String title = rawTitle.strip();
        if (title.isEmpty() || title.codePoints().anyMatch(Character::isISOControl)) {
            throw new IOException("请输入有效的笔记标题。");
        }
        if (title.codePointCount(0, title.length()) > 120) {
            throw new IOException("标题最多支持 120 个字符。");
        }
        return title;
    }

    private static Map<String, Object> newNoteFields(UUID id, String title) {
        var fields = new LinkedHashMap<String, Object>();
        String now = OffsetDateTime.now().toString();
        fields.put("schema_version", 1);
        fields.put("id", id.toString());
        fields.put("type", "note");
        fields.put("title", title);
        fields.put("created_at", now);
        fields.put("updated_at", now);
        return fields;
    }

    private static byte[] encode(Map<String, Object> fields, String body) throws IOException {
        String content = body;
        if (fields != null) {
            String yaml = new Dump(DumpSettings.builder().build()).dumpToString(fields);
            content = "---\n" + yaml + "---\n" + body;
        }
        return encodeRaw(content);
    }

    static byte[] encodeRaw(String content) throws IOException {
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_NOTE_BYTES) {
            throw new IOException("笔记超过 2 MiB，未保存。");
        }
        return bytes;
    }

    static byte[] readBytes(Path path) throws IOException {
        try (var input = Files.newInputStream(path)) {
            byte[] bytes = input.readNBytes(MAX_NOTE_BYTES + 1);
            if (bytes.length > MAX_NOTE_BYTES) {
                throw new IOException("笔记超过 2 MiB。");
            }
            return bytes;
        }
    }

    private static void assertUnchanged(Path file, String expected) throws IOException {
        if (!fingerprint(readBytes(file)).equals(expected)) {
            throw new ModifiedNoteException(file);
        }
    }

    public static final class ModifiedNoteException extends IOException {
        ModifiedNoteException(Path path) {
            super("磁盘文件已被其他程序修改：" + path.getFileName() + "。请重新打开文件后重试。");
        }
    }

    static String normalizedText(String raw) {
        String contents = raw.replace("\r\n", "\n").replace('\r', '\n');
        return contents.startsWith("\uFEFF") ? contents.substring(1) : contents;
    }

    static Note decode(Path path, byte[] bytes) throws IOException {
        String contents = normalizedText(StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString());
        String filename = path.getFileName().toString();
        String title = filename.substring(0, filename.length() - 3);
        UUID id = UUID.nameUUIDFromBytes(path.toString().getBytes(StandardCharsets.UTF_8));
        String fingerprint = fingerprint(bytes);
        var header = FRONT_MATTER.matcher(contents);
        if (!header.find()) {
            var opening = OPENING_DELIMITER.matcher(contents);
            if (opening.find()) {
                String start = contents.substring(opening.end(), firstParagraphEnd(contents, opening.end()));
                if (!start.startsWith("\n") && looksLikeMetadata(start)) {
                    throw new IOException("YAML 元数据缺少结束分隔线。");
                }
            }
            return new Note(id, title, path, null, contents, fingerprint);
        }

        String yaml = header.group(1);
        Map<String, Object> fields;
        try {
            fields = metadata(yaml);
        } catch (IOException exception) {
            if (looksLikeMetadata(yaml)) {
                throw exception;
            }
            return new Note(id, title, path, null, contents, fingerprint);
        }
        Object fieldTitle = fields.get("title");
        if (fieldTitle instanceof String named && !named.isBlank()) {
            title = named.strip();
        }
        if (fields.containsKey("schema_version")) {
            if (!Integer.valueOf(1).equals(fields.get("schema_version"))) {
                throw new IOException("只支持 schema_version 为 1 的笔记。");
            }
            Object type = fields.get("type");
            if (!supportedType(type)) {
                throw new IOException("笔记 type 必须是 note 或 paper。");
            }
            if (!(fieldTitle instanceof String named) || named.isBlank()) {
                throw new IOException("缺少有效标题。");
            }
            id = readId(fields.get("id"));
        }
        PaperData paper = "paper".equals(fields.get("type")) ? PaperYaml.read(fields.get("paper")) : null;
        return new Note(id, title, path, yaml, contents.substring(header.end()), fingerprint, paper);
    }

    private static int firstParagraphEnd(String text, int start) {
        int separator = text.indexOf("\n\n", start);
        return separator >= 0 ? separator : text.length();
    }

    private static boolean looksLikeMetadata(String text) {
        return SCHEMA_MARKER.matcher(text).find() || YAML_FIELD.matcher(text.stripLeading()).lookingAt()
                || (text.stripLeading().startsWith("{") && text.contains(":"));
    }

    private static UUID readId(Object field) throws IOException {
        try {
            String rawId = String.valueOf(field);
            UUID id = UUID.fromString(rawId);
            if (!id.toString().equalsIgnoreCase(rawId)) {
                throw new IllegalArgumentException();
            }
            return id;
        } catch (IllegalArgumentException exception) {
            throw new IOException("id 字段缺少有效 UUID。", exception);
        }
    }

    private static boolean supportedType(Object type) {
        return "note".equals(type) || "paper".equals(type);
    }

    private static Map<String, Object> metadata(String yaml) throws IOException {
        try {
            if (new Load(YAML_SETTINGS).loadFromString(yaml) instanceof Map<?, ?> fields) {
                Map<String, Object> result = new LinkedHashMap<>();
                for (var field : fields.entrySet()) {
                    if (!(field.getKey() instanceof String name)) {
                        throw new IOException("YAML 字段名必须是字符串。");
                    }
                    result.put(name, field.getValue());
                }
                return result;
            }
            throw new IOException("YAML front matter 必须是字段映射。");
        } catch (YamlEngineException exception) {
            throw new IOException("YAML front matter 格式错误。", exception);
        }
    }

    static String fingerprint(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("JDK 缺少 SHA-256。", exception);
        }
    }
}
