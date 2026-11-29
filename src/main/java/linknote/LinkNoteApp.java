package linknote;

import javafx.animation.PauseTransition;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.concurrent.Worker;
import javafx.geometry.Orientation;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ChoiceDialog;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.TextInputDialog;
import javafx.scene.control.TitledPane;
import javafx.scene.control.Tooltip;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.web.WebView;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import javafx.util.Duration;
import linknote.ai.AIClient;
import linknote.ai.MockAIClient;
import linknote.ai.NoteSnapshot;
import linknote.ai.PaperTask;
import linknote.links.LinkIndex;
import linknote.links.NoteCatalog;
import linknote.model.Note;
import linknote.model.PaperData;
import linknote.model.PaperField;
import linknote.model.PaperSource;
import linknote.search.NoteSearch;
import linknote.storage.ImageAttachments;
import linknote.storage.DeletedNotes;
import linknote.storage.MarkdownNoteRepository;
import linknote.storage.NoteRenameService;
import linknote.storage.NoteShareExporter;
import linknote.ui.AIPanel;
import linknote.ui.CodeEditorCompletion;
import linknote.ui.FormulaSuggestions;
import linknote.ui.HelpWindow;
import linknote.ui.MarkdownPreview;
import linknote.ui.NoteGraphView;
import linknote.ui.PaperEditor;
import linknote.ui.VaultTree;
import org.w3c.dom.Element;
import org.w3c.dom.events.EventTarget;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.Function;

public final class LinkNoteApp extends Application {
    private static final Path SAMPLE_NOTE = Path.of("sample_vault", "notes", "matrix_blocking.md");
    private final MarkdownPreview markdown = new MarkdownPreview();
    private final Function<String, AIClient> makeMock;
    private final boolean preferMock;
    private final Path completionWordFile;

    private Stage stage;
    private BorderPane view;
    private Node welcome;
    private Node workspace;
    private ListView<NoteSearch.Result> notes;
    private VaultTree vaultTree;
    private List<Note> savedNotes = List.of();
    private List<Path> folders = List.of();
    private Path selectedFolder;
    private TextField searchField;
    private TextField title;
    private TextArea editor;
    private CodeEditorCompletion codeCompletion;
    private FormulaSuggestions formulaSuggestions;
    private PaperEditor paperEditor;
    private WebView preview;
    private Label folderLabel;
    private Label status;
    private Button graphButton;
    private Button renameButton;
    private Button saveButton;
    private MenuButton aiMenu;
    private MenuButton imageMenu;
    private MenuItem extractItem;
    private MenuItem sourcesItem;
    private MenuItem removeNoteItem;
    private MenuItem restoreNoteItem;
    private MenuItem createFolderItem;
    private MenuItem refreshVaultItem;
    private MenuItem importMarkdownItem;
    private AIPanel aiPanel;
    private HelpWindow helpWindow;
    private NoteGraphView graph;
    private TitledPane backlinks;
    private VBox backlinkEntries;
    private PauseTransition previewDelay;
    private MarkdownNoteRepository repository;
    private NoteCatalog catalog;
    private LinkIndex linkIndex;
    private long vaultSession;
    private long indexGeneration;
    private long editRevision;
    private long formulaLocationRevision;
    private Note currentNote;
    private boolean populating;
    private boolean folderBlocked;
    private boolean indexStale;
    private final BiFunction<NoteCatalog, List<Note>, LinkIndex> indexBuilder;

    public LinkNoteApp() {
        this(MockAIClient::new, false);
    }

    LinkNoteApp(Function<String, AIClient> makeMock, boolean preferMock) {
        this(makeMock, preferMock, CodeEditorCompletion.defaultWordFile());
    }

    LinkNoteApp(Function<String, AIClient> makeMock, boolean preferMock, Path completionWordFile) {
        this(makeMock, preferMock, completionWordFile, null);
    }

    LinkNoteApp(Function<String, AIClient> makeMock, boolean preferMock, Path completionWordFile,
                BiFunction<NoteCatalog, List<Note>, LinkIndex> indexBuilder) {
        this.makeMock = makeMock;
        this.preferMock = preferMock;
        this.completionWordFile = completionWordFile;
        this.indexBuilder = indexBuilder != null ? indexBuilder
                : (next, notes) -> new LinkIndex(next, notes, markdown::wikiReferences);
    }

    public static void main(String[] args) {
        launch(args);
    }

    @Override
    public void start(Stage window) {
        stage = window;
        view = buildView();
        previewDelay = new PauseTransition(Duration.millis(200));
        previewDelay.setOnFinished(event -> refreshPreview());
        preview.getEngine().getLoadWorker().stateProperty().addListener((property, oldState, state) -> {
            if (state == Worker.State.SUCCEEDED) {
                connectPreviewLinks();
            }
        });
        editor.textProperty().addListener((property, oldValue, value) -> {
            if (!populating && currentNote != null) {
                draftChanged();
                previewDelay.playFromStart();
                formulaSuggestions.documentEdited();
            }
        });
        editor.caretPositionProperty().addListener((property, before, after) -> formulaLocationChanged());
        editor.selectionProperty().addListener((property, before, after) -> formulaLocationChanged());
        notes.getSelectionModel().selectedItemProperty().addListener((property, oldResult, result) -> {
            if (!populating && result != null) {
                openNote(result.note());
            }
        });

        Scene scene = new Scene(view, 1200, 740);
        scene.getStylesheets().add(Objects.requireNonNull(getClass().getResource("/linknote.css")).toExternalForm());
        scene.getAccelerators().put(new KeyCodeCombination(KeyCode.S, KeyCombination.SHORTCUT_DOWN), this::saveCurrentNote);
        stage.setTitle("LinkNote");
        stage.setMinWidth(860);
        stage.setMinHeight(560);
        stage.setScene(scene);
        stage.setOnCloseRequest(event -> {
            if (!confirmLeave()) {
                event.consume();
            }
        });
        stage.setOnHidden(event -> {
            previewDelay.stop();
            formulaSuggestions.dismiss();
            graph.close();
            if (aiPanel != null) {
                aiPanel.close();
            }
            if (helpWindow != null) {
                helpWindow.close();
            }
        });
        stage.show();
    }

    private BorderPane buildView() {
        var brand = new Label("LinkNote");
        brand.getStyleClass().add("brand");
        var spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        var open = button("打开文件", "open-button", this::chooseFile);
        var openVault = new MenuItem("打开笔记库");
        openVault.setOnAction(event -> chooseVault());
        importMarkdownItem = new MenuItem("导入 Markdown");
        importMarkdownItem.setDisable(true);
        importMarkdownItem.setOnAction(event -> {
            Path file = chooseMarkdownFile("选择要导入的 Markdown 文件");
            if (file != null) {
                importMarkdown(file);
            }
        });
        refreshVaultItem = new MenuItem("刷新笔记库");
        refreshVaultItem.setDisable(true);
        refreshVaultItem.setOnAction(event -> refreshVault());
        createFolderItem = new MenuItem("新建文件夹");
        createFolderItem.setDisable(true);
        createFolderItem.setOnAction(event -> chooseNewFolder());
        removeNoteItem = new MenuItem("删除当前笔记");
        removeNoteItem.setDisable(true);
        removeNoteItem.setOnAction(event -> chooseDeleteNote());
        restoreNoteItem = new MenuItem("恢复已删除笔记");
        restoreNoteItem.setDisable(true);
        restoreNoteItem.setOnAction(event -> chooseRestoreNote());
        var vaultMenu = new MenuButton("笔记库", null, openVault, importMarkdownItem, refreshVaultItem, createFolderItem,
                removeNoteItem, restoreNoteItem);
        vaultMenu.setId("vault-menu");
        var example = button("打开示例", "example-button", () -> openFile(SAMPLE_NOTE));
        var create = button("新建笔记", "new-button", () -> chooseNewNote(false));
        var createPaper = button("新建 Paper", "new-paper-button", () -> chooseNewNote(true));
        renameButton = button("重命名", "rename-button", this::chooseRename);
        renameButton.setDisable(true);
        graphButton = button("图谱", "graph-button", this::toggleGraph);
        graphButton.setDisable(true);
        var readingItem = new MenuItem("总结当前材料");
        readingItem.setOnAction(event -> openAI(false));
        extractItem = new MenuItem("提取论文信息");
        extractItem.setOnAction(event -> openAI(true));
        sourcesItem = new MenuItem("查看与核验来源");
        sourcesItem.setOnAction(event -> showPaperSources());
        var completeFormula = new MenuItem("补全当前公式");
        completeFormula.setOnAction(event -> openFormulaCompletion());
        var inlineFormula = new MenuItem("就地补全公式");
        inlineFormula.setAccelerator(new KeyCodeCombination(KeyCode.SLASH, KeyCombination.ALT_DOWN));
        inlineFormula.setOnAction(event -> triggerFormulaSuggestion());
        aiMenu = new MenuButton("AI", null, readingItem, extractItem, sourcesItem, completeFormula, inlineFormula);
        aiMenu.setId("ai-menu");
        aiMenu.setDisable(true);
        var insertImage = new MenuItem("插入图片");
        insertImage.setOnAction(event -> chooseImage());
        var export = new MenuItem("导出单篇分享包");
        export.setOnAction(event -> chooseShare());
        var imageHelp = new MenuItem("图片分享帮助");
        imageHelp.setOnAction(event -> showHelp(HelpWindow.Topic.IMAGES));
        imageMenu = new MenuButton("图片与分享", null, insertImage, export, imageHelp);
        imageMenu.setId("image-menu");
        imageMenu.setDisable(true);
        saveButton = button("保存", "save-button", this::saveCurrentNote);
        saveButton.getStyleClass().add("primary");
        saveButton.setDisable(true);
        var help = button("帮助", "help-button", () -> showHelp(HelpWindow.Topic.QUICK_START));
        var configureCompletion = new MenuItem("自定义补全");
        configureCompletion.setOnAction(event -> codeCompletion.showWordSettings(stage));
        var configureFormula = new MenuItem("公式补全设置");
        configureFormula.setOnAction(event -> formulaSuggestions.showSettings(stage));
        var settings = new MenuButton("设置", null, configureCompletion, configureFormula);
        settings.setId("settings-menu");
        var toolbar = new HBox(9, brand, spacer, vaultMenu, open, example, create, createPaper, renameButton, graphButton,
                aiMenu, imageMenu, saveButton, settings, help);
        toolbar.setAlignment(Pos.CENTER_LEFT);
        toolbar.getStyleClass().add("toolbar");

        var welcomeTitle = new Label("打开一篇 Markdown 笔记");
        welcomeTitle.getStyleClass().add("welcome-title");
        var hint = new Label("选择笔记库文件夹，或直接打开一个 Markdown 文件。");
        hint.getStyleClass().add("secondary");
        var welcomeOpen = button("打开文件", "welcome-open-button", this::chooseFile);
        var welcomeVault = button("打开笔记库", "welcome-vault-button", this::chooseVault);
        welcomeVault.getStyleClass().add("primary");
        var welcomeActions = new HBox(9, welcomeVault, welcomeOpen);
        welcomeActions.setAlignment(Pos.CENTER);
        var welcomeContent = new VBox(15, welcomeTitle, hint, welcomeActions);
        welcomeContent.setAlignment(Pos.CENTER);
        welcome = new StackPane(welcomeContent);
        welcome.setId("welcome");
        welcome.getStyleClass().add("welcome");

        status = new Label("未打开笔记");
        status.setId("save-status");
        status.getStyleClass().add("status");
        workspace = buildWorkspace();
        graph = new NoteGraphView(this::openNote, () -> showHelp(HelpWindow.Topic.GRAPH));
        return new BorderPane(welcome, toolbar, null, status, null);
    }

    private Node buildWorkspace() {
        folderLabel = new Label();
        folderLabel.getStyleClass().add("secondary");
        searchField = new TextField();
        searchField.setId("note-search");
        searchField.setPromptText("搜索标题和正文");
        searchField.setAccessibleText("搜索标题和正文");
        searchField.getStyleClass().add("note-search");
        var clearSearch = button("×", "clear-search", searchField::clear);
        clearSearch.setTooltip(new Tooltip("清除搜索"));
        clearSearch.setAccessibleText("清除搜索");
        clearSearch.getStyleClass().add("clear-search");
        clearSearch.visibleProperty().bind(searchField.textProperty().isNotEmpty());
        clearSearch.managedProperty().bind(clearSearch.visibleProperty());
        HBox.setHgrow(searchField, Priority.ALWAYS);
        var searchRow = new HBox(5, searchField, clearSearch);
        searchRow.setAlignment(Pos.CENTER_LEFT);

        notes = new ListView<>();
        notes.setId("notes-list");
        vaultTree = new VaultTree(entry -> {
            if (entry.note() == null) {
                selectedFolder = entry.path();
            } else {
                openNote(entry.note());
            }
        });
        notes.visibleProperty().bind(searchField.textProperty().isNotEmpty());
        notes.managedProperty().bind(notes.visibleProperty());
        vaultTree.visibleProperty().bind(notes.visibleProperty().not());
        vaultTree.managedProperty().bind(vaultTree.visibleProperty());
        var noResults = new Label("没有符合条件的笔记");
        noResults.getStyleClass().add("secondary");
        notes.setPlaceholder(noResults);
        searchField.textProperty().addListener((property, oldQuery, query) -> refreshNoteList());
        searchField.setOnAction(event -> {
            if (!notes.getItems().isEmpty()) {
                openNote(notes.getItems().getFirst().note());
            }
        });
        searchField.setOnKeyPressed(event -> {
            if (event.getCode() == KeyCode.ESCAPE && !searchField.getText().isEmpty()) {
                searchField.clear();
                event.consume();
            }
        });
        notes.setCellFactory(list -> new ListCell<>() {
            private final Label name = new Label();
            private final Label filename = new Label();
            private final Label snippet = new Label();
            private final VBox content = new VBox(3, name, filename, snippet);

            {
                name.getStyleClass().add("list-title");
                filename.getStyleClass().add("list-filename");
                snippet.getStyleClass().add("list-snippet");
                snippet.setWrapText(true);
                snippet.managedProperty().bind(snippet.visibleProperty());
                for (Label label : List.of(name, filename, snippet)) {
                    label.maxWidthProperty().bind(Bindings.max(0, widthProperty().subtract(20)));
                }
            }

            @Override
            protected void updateItem(NoteSearch.Result result, boolean empty) {
                super.updateItem(result, empty);
                if (empty || result == null) {
                    setGraphic(null);
                    setTooltip(null);
                } else {
                    Note note = result.note();
                    name.setText(note.title());
                    filename.setText(repository.root().relativize(note.path()).toString());
                    snippet.setText(result.snippet());
                    snippet.setVisible(!result.snippet().isEmpty());
                    setGraphic(content);
                    setTooltip(new Tooltip(note.title() + "\n" + note.path()));
                }
            }
        });
        var library = section("笔记", folderLabel, searchRow, vaultTree, notes);
        VBox.setVgrow(vaultTree, Priority.ALWAYS);
        VBox.setVgrow(notes, Priority.ALWAYS);
        library.setPrefWidth(207);
        library.setMinWidth(185);

        title = new TextField();
        title.setId("note-title");
        title.setPromptText("笔记标题");
        title.setEditable(false);
        title.setTooltip(new Tooltip("用工具栏的「重命名」修改笔记标题或文件名。"));
        title.getStyleClass().add("note-title");
        editor = new TextArea();
        editor.setId("note-editor");
        editor.setWrapText(true);
        editor.setPromptText("在这里编写 Markdown");
        codeCompletion = new CodeEditorCompletion(editor, completionWordFile);
        formulaSuggestions = new FormulaSuggestions(editor, completionWordFile.resolveSibling("formula_suggestions.settings"),
                this::captureFormula, this::matchesFormula, this::insertFormula, this::formulaSuggestionStatus,
                makeMock, preferMock);
        paperEditor = new PaperEditor(this::draftChanged);
        var editorPane = section("Markdown", paperEditor, editor);
        editorPane.setMinWidth(245);
        VBox.setVgrow(editor, Priority.ALWAYS);

        preview = new WebView();
        preview.setId("note-preview");
        preview.setMinWidth(0);
        preview.setMinHeight(100);
        preview.setContextMenuEnabled(false);
        preview.getEngine().setCreatePopupHandler(features -> null);
        backlinkEntries = new VBox(3);
        var scroll = new ScrollPane(backlinkEntries);
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        scroll.setPrefViewportHeight(82);
        backlinks = new TitledPane("引用此笔记", scroll);
        backlinks.setId("backlinks");
        backlinks.setAnimated(false);
        backlinks.setMaxHeight(Region.USE_PREF_SIZE);
        var previewContent = new SplitPane(preview, backlinks);
        previewContent.setOrientation(Orientation.VERTICAL);
        previewContent.setDividerPositions(0.81);
        // The drawer keeps its own height when the window is resized.
        SplitPane.setResizableWithParent(backlinks, false);
        backlinks.expandedProperty().addListener((property, oldValue, expanded) ->
                previewContent.setDividerPositions(expanded ? 0.81 : 1));
        var previewPane = section("预览", previewContent);
        previewPane.setMinWidth(245);
        VBox.setVgrow(previewContent, Priority.ALWAYS);
        var split = new SplitPane(editorPane, previewPane);
        split.setDividerPositions(0.49);

        var document = new VBox(10, title, split);
        VBox.setVgrow(split, Priority.ALWAYS);
        HBox.setHgrow(document, Priority.ALWAYS);
        var body = new HBox(12, library, document);
        body.getStyleClass().add("workspace");
        return body;
    }

    private VBox section(String title, Node... children) {
        var label = new Label(title);
        label.getStyleClass().add("section-title");
        var box = new VBox(8, label);
        box.getChildren().addAll(children);
        box.getStyleClass().add("pane");
        return box;
    }

    private Button button(String caption, String id, Runnable action) {
        var button = new Button(caption);
        button.setId(id);
        button.setOnAction(event -> action.run());
        return button;
    }

    private void chooseFile() {
        Path file = chooseMarkdownFile("打开 Markdown 文件");
        if (file != null) {
            openFile(file);
        }
    }

    private Path chooseMarkdownFile(String caption) {
        var chooser = new FileChooser();
        chooser.setTitle(caption);
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Markdown (*.md)", "*.md", "*.MD"));
        if (repository != null && Files.isDirectory(repository.root())) {
            chooser.setInitialDirectory(repository.root().toFile());
        }
        var file = chooser.showOpenDialog(stage);
        return file == null ? null : file.toPath();
    }

    // Also used by the desktop test after supplying a file choice.
    void importMarkdown(Path file) {
        if (repository == null || folderBlocked || indexStale) {
            return;
        }
        try {
            var plan = repository.prepareImport(file, selectedFolder);
            if (!confirmMarkdownImport(plan) || !confirmLeave()) {
                return;
            }
            var result = plan.save();
            showFolder(repository, result.scanBeforeWrite(), result.note());
            if (!indexStale) {
                status.setText("已导入 · " + result.note().path().getFileName());
            }
        } catch (IOException failure) {
            showMessage("无法导入 Markdown", file + "\n\n" + failure.getMessage());
        }
    }

    private boolean confirmMarkdownImport(MarkdownNoteRepository.ImportPlan plan) {
        var note = plan.note();
        var confirm = new ButtonType("确认导入", ButtonBar.ButtonData.OK_DONE);
        var dialog = new Alert(Alert.AlertType.CONFIRMATION, "", confirm, ButtonType.CANCEL);
        dialog.initOwner(stage);
        dialog.setHeaderText("导入预检 · " + note.title());
        dialog.setResizable(true);
        var details = new Label("源文件 · " + plan.source() + "\n保存到 · " + note.path()
                + "\n笔记类型 · " + (note.isPaper() ? "Paper" : "Note") + "\nUUID · " + note.id()
                + (plan.addedFields().isEmpty() ? "\n沿用现有字段" : "\n补齐字段 · " + String.join("、", plan.addedFields())));
        details.setWrapText(true);
        String body = note.body();
        int previewEnd = body.offsetByCodePoints(0, Math.min(body.codePointCount(0, body.length()), 4000));
        var previewText = new TextArea(body.substring(0, previewEnd));
        previewText.setId("import-markdown-preview");
        previewText.setEditable(false);
        previewText.setWrapText(true);
        previewText.setPrefSize(530, 200);
        var panel = new VBox(8, details, new Label(previewEnd == body.length() ? "正文预览" : "正文预览（前 4000 字符）"),
                previewText);
        if (!plan.source().getParent().equals(note.path().getParent()) && !markdown.imageReferences(body).isEmpty()) {
            var hint = new Label("正文中的图片链接会原样保留。导入后，相对路径从目标文件夹解析。");
            hint.setWrapText(true);
            panel.getChildren().add(hint);
        }
        dialog.getDialogPane().setContent(panel);
        return dialog.showAndWait().orElse(ButtonType.CANCEL) == confirm;
    }

    private void chooseVault() {
        var chooser = new DirectoryChooser();
        chooser.setTitle("打开笔记库");
        if (repository != null && Files.isDirectory(repository.root())) {
            chooser.setInitialDirectory(repository.root().toFile());
        }
        var directory = chooser.showDialog(stage);
        if (directory != null) {
            openVault(directory.toPath());
        }
    }

    void openVault(Path directory) {
        if (!confirmLeave()) {
            return;
        }
        try {
            var next = new MarkdownNoteRepository(directory);
            var scan = scanVault(next);
            if (scan != null) {
                showFolder(next, scan, scan.notes().stream().findFirst().orElse(null));
            }
        } catch (IOException failure) {
            showMessage("无法打开笔记库", failure.getMessage());
        }
    }

    private MarkdownNoteRepository.ScanResult scanVault(MarkdownNoteRepository next) throws IOException {
        if (!confirmRecovery(next)) {
            return null;
        }
        var scan = next.scanWorkspace();
        boolean recovered = false;
        for (Path folder : scan.folders()) {
            // Older versions stored journals in the selected note's directory.
            if (!folder.equals(next.root()) && Files.exists(folder.resolve(".linknote/rename_operations"),
                    java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                var legacy = MarkdownNoteRepository.singleFolder(folder);
                if (!new NoteRenameService(legacy, markdown::wikiReferences).pendingOperations().isEmpty()) {
                    if (!confirmRecovery(legacy)) {
                        return null;
                    }
                    recovered = true;
                }
            }
        }
        return recovered ? next.scanWorkspace() : scan;
    }

    private void refreshVault() {
        if (repository == null || !confirmLeave()) {
            return;
        }
        try {
            var scan = scanVault(repository);
            if (scan != null) {
                var selection = currentNote == null ? null : currentNote.path();
                var selected = scan.notes().stream().filter(note -> note.path().equals(selection)).findFirst()
                        .orElseGet(() -> scan.notes().stream().findFirst().orElse(null));
                showFolder(repository, scan, selected);
            }
        } catch (IOException failure) {
            showMessage("无法刷新笔记库", failure.getMessage());
        }
    }

    private void chooseNewFolder() {
        var dialog = new TextInputDialog();
        dialog.initOwner(stage);
        dialog.setTitle("新建文件夹");
        dialog.setHeaderText("在「" + selectedFolder.getFileName() + "」下新建文件夹");
        dialog.setContentText("文件夹名称");
        dialog.showAndWait().ifPresent(name -> {
            try {
                selectedFolder = repository.createFolder(selectedFolder, name);
                var updated = new ArrayList<>(folders);
                updated.add(selectedFolder);
                folders = updated.stream().sorted().toList();
                refreshVaultTree(selectedFolder);
            } catch (IOException failure) {
                showMessage("无法新建文件夹", failure.getMessage());
            }
        });
    }

    private void chooseDeleteNote() {
        if (currentNote == null || folderBlocked || indexStale || !confirmLeave()) {
            return;
        }
        var note = currentNote;
        var references = linkIndex.backlinks(note).stream()
                .map(source -> repository.root().relativize(source.path()).toString()).toList();
        var remove = new ButtonType("移入恢复区", ButtonBar.ButtonData.OK_DONE);
        var prompt = new Alert(Alert.AlertType.CONFIRMATION, "原文件将移入本笔记库的恢复区。\n"
                + (references.isEmpty() ? "当前没有来自其他笔记的引用。"
                : "下列笔记中的引用将失效：\n" + String.join("\n", references)), remove, ButtonType.CANCEL);
        prompt.initOwner(stage);
        prompt.setHeaderText("删除「" + note.title() + "」");
        prompt.setResizable(true);
        if (prompt.showAndWait().orElse(ButtonType.CANCEL) != remove) {
            return;
        }
        try {
            new DeletedNotes(repository).moveToRecovery(note);
        } catch (IOException failure) {
            showMessage("无法删除笔记", failure.getMessage());
            return;
        }
        savedNotes = savedNotes.stream().filter(item -> !item.id().equals(note.id())).toList();
        rebuildLinks();
        selectedFolder = note.path().getParent();
        displayNote(null);
        refreshVaultTree(selectedFolder);
        refreshNoteList();
        if (!indexStale) {
            status.setText("已移入恢复区 · " + note.path().getFileName());
        }
    }

    private void chooseRestoreNote() {
        if (repository == null || folderBlocked || indexStale || !confirmLeave()) {
            return;
        }
        try {
            var recovery = new DeletedNotes(repository);
            var entries = recovery.list();
            if (entries.isEmpty()) {
                showMessage("没有待恢复的笔记", "从该笔记库删除的文件会出现在这里。");
                return;
            }
            var dialog = new ChoiceDialog<>(entries.getFirst(), entries);
            dialog.initOwner(stage);
            dialog.setTitle("恢复已删除笔记");
            dialog.setHeaderText("选择要恢复到原位置的笔记");
            var entry = dialog.showAndWait();
            if (entry.isPresent()) {
                var restored = recovery.restore(entry.get());
                replaceListedNote(restored);
                displayNote(restored);
            }
        } catch (IOException failure) {
            showMessage("无法恢复笔记", failure.getMessage());
        }
    }

    private void chooseImage() {
        var chooser = new FileChooser();
        chooser.setTitle("插入 PNG 或 JPEG 图片");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("PNG / JPEG 图片", "*.png", "*.jpg", "*.jpeg"));
        var selected = chooser.showOpenDialog(stage);
        if (selected != null) {
            insertImage(selected.toPath());
        }
    }

    void insertImage(Path selected) {
        if (currentNote == null || folderBlocked) {
            return;
        }
        try {
            String reference = new ImageAttachments(repository.root()).importImage(currentNote.path(), selected);
            showWorkspace();
            editor.replaceSelection(reference);
            editor.requestFocus();
        } catch (IOException failure) {
            showMessage("无法插入图片", failure.getMessage());
        }
    }

    private void chooseShare() {
        if (currentNote == null || folderBlocked) {
            return;
        }
        var chooser = new FileChooser();
        chooser.setTitle("导出单篇分享包");
        chooser.setInitialDirectory(repository.root().toFile());
        String filename = currentNote.path().getFileName().toString();
        chooser.setInitialFileName(filename.substring(0, filename.length() - 3) + "-share.zip");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("ZIP 分享包", "*.zip"));
        var output = chooser.showSaveDialog(stage);
        if (output != null) {
            exportShare(output.toPath());
        }
    }

    void exportShare(Path output) {
        if (currentNote == null || folderBlocked || !confirmSaveForShare()) {
            return;
        }
        try {
            var result = new NoteShareExporter(repository, markdown::imageReferences, markdown::hasTitleHeading)
                    .export(currentNote, output);
            status.setText("已导出 " + result.file().getFileName() + " · " + result.images() + " 张图片");
            status.setTooltip(new Tooltip(result.file().toString()));
        } catch (IOException failure) {
            showMessage("无法导出分享包", failure.getMessage());
        }
    }

    private boolean confirmSaveForShare() {
        if (!isDirty()) {
            return true;
        }
        var save = new ButtonType("保存并导出", ButtonBar.ButtonData.YES);
        var prompt = new Alert(Alert.AlertType.CONFIRMATION, "分享包使用已保存的笔记。请先保存当前草稿。",
                save, ButtonType.CANCEL);
        prompt.initOwner(stage);
        prompt.setHeaderText(currentNote.title());
        return prompt.showAndWait().orElse(ButtonType.CANCEL) == save && saveCurrentNote();
    }

    // Also used by the window test after it supplies a file choice.
    void openFile(Path file) {
        if (!confirmLeave()) {
            return;
        }
        try {
            Path path = file.toAbsolutePath().normalize();
            var next = repository != null && repository.includesSubfolders() && path.startsWith(repository.root())
                    ? repository : MarkdownNoteRepository.singleFolder(path.getParent());
            var scan = scanVault(next);
            if (scan == null) {
                return;
            }
            Path selected = path.toRealPath();
            var note = scan.notes().stream().filter(item -> item.path().equals(selected)).findFirst();
            if (note.isEmpty()) {
                next.read(path);
                throw new IOException("文件无法在当前目录载入。请检查文件 UUID 是否重复。");
            }
            showFolder(next, scan, note.get());
        } catch (IOException exception) {
            showMessage("无法打开 Markdown 文件", exception.getMessage());
        }
    }

    private void chooseNewNote(boolean paper) {
        var dialog = new TextInputDialog();
        dialog.initOwner(stage);
        dialog.setTitle(paper ? "新建 Paper" : "新建笔记");
        dialog.setHeaderText(paper ? "新建论文阅读笔记" : "新建 Markdown 笔记");
        dialog.setContentText("笔记标题");
        var result = dialog.showAndWait();
        if (result.isEmpty()) {
            return;
        }
        Path directory = repository == null ? chooseNewNoteFolder() : selectedFolder;
        if (directory != null) {
            createNote(directory, result.get(), paper);
        }
    }

    private Path chooseNewNoteFolder() {
        var chooser = new DirectoryChooser();
        chooser.setTitle("选择新笔记的保存目录");
        var folder = chooser.showDialog(stage);
        return folder == null ? null : folder.toPath();
    }

    private void createNote(Path directory, String newTitle, boolean paper) {
        if (!confirmLeave()) {
            return;
        }
        try {
            var next = repository == null ? MarkdownNoteRepository.singleFolder(directory) : repository;
            var scan = scanVault(next);
            if (scan == null) {
                return;
            }
            Note created = next.create(directory, newTitle, paper);
            showFolder(next, scan, created);
            if (!indexStale) {
                status.setText("已新建 · " + created.path().getFileName());
            }
            editor.requestFocus();
        } catch (IOException exception) {
            showMessage("无法新建笔记", exception.getMessage());
        }
    }

    private void chooseRename() {
        if (currentNote == null || folderBlocked || indexStale || !confirmLeave()) {
            return;
        }
        var newTitle = new TextField(currentNote.title());
        newTitle.setId("rename-title");
        String filename = currentNote.path().getFileName().toString();
        var newStem = new TextField(filename.substring(0, filename.length() - 3));
        newStem.setId("rename-filename");
        var fields = new GridPane(10, 10);
        fields.addRow(0, new Label("笔记标题"), newTitle);
        fields.addRow(1, new Label("文件名"), new HBox(5, newStem, new Label(".md")));
        var form = new Dialog<ButtonType>();
        form.initOwner(stage);
        form.setTitle("重命名笔记");
        form.setHeaderText("修改标题或文件名");
        form.getDialogPane().setContent(fields);
        var inspect = new ButtonType("查看影响", ButtonBar.ButtonData.OK_DONE);
        form.getDialogPane().getButtonTypes().addAll(inspect, ButtonType.CANCEL);
        if (form.showAndWait().orElse(ButtonType.CANCEL) != inspect) {
            return;
        }

        var renamer = new NoteRenameService(repository, markdown::wikiReferences);
        NoteRenameService.Plan plan;
        try {
            plan = renamer.prepare(currentNote, newTitle.getText(), newStem.getText());
        } catch (IOException failure) {
            showMessage("无法生成重命名清单", failure.getMessage());
            return;
        }
        var apply = new ButtonType("重命名", ButtonBar.ButtonData.OK_DONE);
        var confirmation = new Alert(Alert.AlertType.CONFIRMATION, "", apply, ButtonType.CANCEL);
        confirmation.initOwner(stage);
        confirmation.setHeaderText("确认重命名");
        var change = new Label(filename + " → " + plan.renamed().path().getFileName() + "\n" + plan.renamed().title());
        change.setWrapText(true);
        var files = new ListView<>(javafx.collections.FXCollections.observableArrayList(
                plan.affectedFiles().stream().map(path -> repository.root().relativize(path).toString()).toList()));
        files.setPrefHeight(Math.min(170, 32 * plan.affectedFiles().size() + 8));
        var details = new VBox(8, change, new Label("将备份并更新以下文件"), files);
        if (!plan.notice().isEmpty()) {
            var notice = new Label(plan.notice());
            notice.setWrapText(true);
            details.getChildren().add(notice);
        }
        confirmation.getDialogPane().setContent(details);
        confirmation.setResizable(true);
        if (confirmation.showAndWait().orElse(ButtonType.CANCEL) != apply) {
            return;
        }

        try {
            renamer.commit(plan);
        } catch (IOException failure) {
            refreshAfterRenameFailure(renamer);
            showMessage("重命名已停止", failure.getMessage());
            return;
        }
        try {
            reloadNote(plan.renamed());
            if (!indexStale) {
                status.setText("已重命名 · " + plan.renamed().path().getFileName());
            }
        } catch (IOException failure) {
            blockFolder("已重命名，请重新打开新文件以刷新目录。");
            showMessage("已重命名，目录待刷新", plan.renamed().path() + "\n" + failure.getMessage());
        }
    }

    private boolean confirmRecovery(MarkdownNoteRepository next) throws IOException {
        var renamer = new NoteRenameService(next, markdown::wikiReferences);
        if (renamer.pendingOperations().isEmpty()) {
            return true;
        }
        if (repository != null && (repository.root().equals(next.root())
                || repository.includesSubfolders() && next.root().startsWith(repository.root()))) {
            blockFolder("发现未完成的重命名，请重新打开此目录中的文件并恢复。");
        }
        var recover = new ButtonType("尝试恢复", ButtonBar.ButtonData.OK_DONE);
        var prompt = new Alert(Alert.AlertType.CONFIRMATION, "恢复会核对磁盘文件与备份的版本。\n" + next.root(),
                recover, ButtonType.CANCEL);
        prompt.initOwner(stage);
        prompt.setHeaderText("发现未完成的重命名");
        if (prompt.showAndWait().orElse(ButtonType.CANCEL) != recover) {
            return false;
        }
        renamer.recoverPending();
        return true;
    }

    private void refreshAfterRenameFailure(NoteRenameService renamer) {
        try {
            if (!renamer.pendingOperations().isEmpty()) {
                blockFolder("重命名待恢复，请重新打开此目录中的文件并按提示处理。");
            } else if (!isDirty()) {
                reloadNote(currentNote);
            }
        } catch (IOException failure) {
            blockFolder("目录待刷新，请重新打开笔记。");
        }
    }

    private void reloadNote(Note expected) throws IOException {
        var scan = repository.scanWorkspace();
        Note selected = scan.notes().stream().filter(note -> note.id().equals(expected.id()) && note.path().equals(expected.path()))
                .findFirst().orElseThrow(() -> new IOException("找不到与笔记身份对应的文件。"));
        showFolder(repository, scan, selected);
    }

    private void blockFolder(String message) {
        folderBlocked = true;
        aiMenu.setDisable(true);
        imageMenu.setDisable(true);
        notifyAIOfChange();
        showWorkspace();
        renameButton.setDisable(true);
        graphButton.setDisable(true);
        vaultTree.setDisable(true);
        createFolderItem.setDisable(true);
        removeNoteItem.setDisable(true);
        restoreNoteItem.setDisable(true);
        importMarkdownItem.setDisable(true);
        saveButton.setDisable(true);
        notes.setDisable(true);
        searchField.setDisable(true);
        backlinks.setDisable(true);
        editor.setEditable(false);
        paperEditor.setDisable(true);
        status.setText(message);
    }

    private void showFolder(MarkdownNoteRepository next, MarkdownNoteRepository.ScanResult scan, Note selected) {
        boolean differentFolder = repository == null || !repository.root().equals(next.root());
        repository = next;
        vaultSession++;
        savedNotes = scan.notes();
        if (selected != null && !savedNotes.contains(selected)) {
            var updated = new ArrayList<>(savedNotes);
            updated.add(selected);
            updated.sort(MarkdownNoteRepository.NOTE_ORDER);
            savedNotes = List.copyOf(updated);
        }
        folders = scan.folders();
        if (differentFolder || selectedFolder == null || !folders.contains(selectedFolder)) {
            selectedFolder = next.root();
        }
        folderBlocked = false;
        notes.setDisable(false);
        vaultTree.setDisable(false);
        createFolderItem.setDisable(!next.includesSubfolders());
        refreshVaultItem.setDisable(false);
        searchField.setDisable(false);
        showScanSummary(scan.problems());
        if (differentFolder) {
            searchField.clear();
        }
        showWorkspace();
        rebuildLinks();
        displayNote(selected);
        refreshVaultTree(selected == null ? selectedFolder : selected.path());
        refreshNoteList();
    }

    private void showScanSummary(List<String> problems) {
        Path directory = repository.root();
        String folder = directory.getFileName() == null ? directory.toString() : directory.getFileName().toString();
        folderLabel.setText(problems.isEmpty() ? folder : folder + " · " + problems.size() + " 篇未载入");
        folderLabel.setTooltip(new Tooltip(directory + (problems.isEmpty() ? "" : "\n" + String.join("\n", problems))));
    }

    private void refreshVaultTree(Path selection) {
        vaultTree.refresh(repository.root(), folders, savedNotes, selection);
    }

    private void openNote(Note listed) {
        if (folderBlocked) {
            return;
        }
        if (currentNote != null && listed.path().equals(currentNote.path())) {
            selectCurrent();
            selectedFolder = listed.path().getParent();
            vaultTree.select(listed.path());
            showWorkspace();
            return;
        }
        if (!confirmLeave()) {
            selectCurrent();
            vaultTree.select(currentNote == null ? selectedFolder : currentNote.path());
            return;
        }
        try {
            Note read = repository.read(listed.path());
            if (!read.id().equals(listed.id()) || !read.title().equals(listed.title())) {
                throw new IOException("标题或 UUID 已在外部更改，请刷新笔记库。");
            }
            if (!read.fingerprint().equals(listed.fingerprint())) {
                replaceListedNote(read);
            }
            showWorkspace();
            displayNote(read);
        } catch (IOException exception) {
            selectCurrent();
            vaultTree.select(currentNote == null ? selectedFolder : currentNote.path());
            showMessage("无法打开笔记", exception.getMessage());
        }
    }

    private void displayNote(Note note) {
        previewDelay.stop();
        codeCompletion.dismiss();
        formulaSuggestions.dismiss();
        currentNote = note;
        editRevision++;
        boolean hasNote = note != null;
        editor.setEditable(hasNote);
        paperEditor.setDisable(!hasNote);
        aiMenu.setDisable(!hasNote);
        imageMenu.setDisable(!hasNote);
        extractItem.setDisable(!hasNote || !note.isPaper());
        sourcesItem.setDisable(!hasNote || !note.isPaper());
        if (hasNote) {
            selectedFolder = note.path().getParent();
            vaultTree.select(note.path());
        }
        populating = true;
        editor.setText(hasNote ? note.body() : "");
        paperEditor.display(hasNote ? note.paper() : null);
        title.setText(hasNote ? note.title() : "");
        populating = false;
        updateRelationshipControls();
        selectCurrent();
        refreshDraftStatus();
        refreshPreview();
        showBacklinks();
        notifyAIOfChange();
    }

    private void selectCurrent() {
        populating = true;
        var selection = notes.getSelectionModel();
        notes.getItems().stream().filter(result -> currentNote != null && result.note().id().equals(currentNote.id()))
                .findFirst().ifPresentOrElse(selection::select, selection::clearSelection);
        populating = false;
    }

    private void refreshNoteList() {
        if (folderBlocked) {
            return;
        }
        populating = true;
        notes.getItems().setAll(NoteSearch.find(savedNotes, searchField.getText()));
        populating = false;
        selectCurrent();
    }

    private boolean isDirty() {
        return currentNote != null && (!currentNote.body().equals(editor.getText()) || paperEditor.isDirty());
    }

    private void draftChanged() {
        if (!populating && currentNote != null) {
            editRevision++;
            refreshDraftStatus();
            notifyAIOfChange();
        }
    }

    private void notifyAIOfChange() {
        if (aiPanel != null) {
            aiPanel.documentChanged();
        }
    }

    private void formulaLocationChanged() {
        formulaLocationRevision++;
        formulaSuggestions.positionChanged();
        notifyAIOfChange();
    }

    private void formulaSuggestionStatus(String message) {
        if (message.isEmpty()) {
            refreshDraftStatus();
        } else {
            status.setText(message);
        }
    }

    private void refreshDraftStatus() {
        if (!populating && !folderBlocked) {
            boolean dirty = isDirty();
            saveButton.setDisable(!dirty);
            String label = currentNote == null ? "请选择或新建笔记"
                    : (dirty ? "未保存修改 · " : "已保存 · ") + currentNote.path().getFileName();
            if (!indexStale) {
                status.setTooltip(null);
            }
            status.setText(indexStale ? label + " · 索引待重建" : label);
        }
    }

    private boolean saveCurrentNote() {
        if (folderBlocked) {
            return false;
        }
        if (!isDirty()) {
            return true;
        }
        try {
            var draft = paperEditor.isDirty() ? paperEditor.draft() : currentNote.paper();
            finishSave(repository.save(currentNote, currentNote.title(), editor.getText(), draft), false);
            return true;
        } catch (MarkdownNoteRepository.ModifiedNoteException conflict) {
            resolveSaveConflict(conflict);
            return false;
        } catch (IOException exception) {
            status.setText("保存失败，草稿仍在编辑区");
            showMessage("保存失败", exception.getMessage());
            return false;
        }
    }

    private void resolveSaveConflict(IOException conflict) {
        status.setText("保存失败，草稿仍在编辑区");
        var reload = new ButtonType("重新加载磁盘版", ButtonBar.ButtonData.NO);
        var copy = new ButtonType("另存草稿副本", ButtonBar.ButtonData.YES);
        var keep = new ButtonType("确定", ButtonBar.ButtonData.CANCEL_CLOSE);
        var dialog = new Alert(Alert.AlertType.WARNING,
                conflict.getMessage() + "\n重新加载会放弃草稿，另存会在原文件夹生成一篇新笔记。", reload, copy, keep);
        dialog.initOwner(stage);
        dialog.setHeaderText("保存失败");
        var choice = dialog.showAndWait().orElse(keep);
        try {
            if (choice == copy) {
                var draft = paperEditor.isDirty() ? paperEditor.draft() : currentNote.paper();
                var scan = repository.scanWorkspace();
                var saved = repository.saveDraftCopy(currentNote, editor.getText(), draft);
                showFolder(repository, scan, saved);
            } else if (choice == reload) {
                var scan = repository.scanWorkspace();
                var disk = scan.notes().stream().filter(note -> note.path().equals(currentNote.path())).findFirst()
                        .orElseThrow(() -> new IOException("磁盘文件已移走或无法读入。草稿仍在编辑区，可另存副本。"));
                showFolder(repository, scan, disk);
            }
        } catch (IOException failure) {
            showMessage("无法处理保存冲突", failure.getMessage());
        }
    }

    private void finishSave(Note saved, boolean refreshEditor) {
        formulaSuggestions.dismiss();
        currentNote = saved;
        if (refreshEditor) {
            populating = true;
            editor.setText(saved.body());
            paperEditor.display(saved.paper());
            populating = false;
            refreshPreview();
        } else {
            paperEditor.markSaved(saved.paper());
        }
        replaceListedNote(saved);
        refreshDraftStatus();
        showBacklinks();
        notifyAIOfChange();
        if (indexStale) {
            long session = vaultSession;
            Platform.runLater(() -> {
                if (vaultSession == session && indexStale && !folderBlocked && stage.isShowing()) {
                    rebuildIndexFromDisk();
                }
            });
        }
    }

    private boolean matches(NoteSnapshot snapshot) {
        return !folderBlocked && snapshot.isCurrent(vaultSession, currentNote, editRevision);
    }

    private void showHelp(HelpWindow.Topic topic) {
        if (helpWindow == null) {
            helpWindow = new HelpWindow(stage);
        }
        helpWindow.open(topic);
    }

    private void openAI(boolean paper) {
        if (folderBlocked || currentNote == null || (paper && !currentNote.isPaper())) {
            return;
        }
        PaperData paperDraft;
        try {
            paperDraft = paper ? paperEditor.draft() : null;
        } catch (IOException invalidDraft) {
            showMessage("请检查论文草稿", invalidDraft.getMessage());
            return;
        }
        var range = editor.getSelection();
        String document = editor.getText();
        var snapshot = NoteSnapshot.capture(vaultSession, currentNote, editRevision, document,
                currentNote.isPaper() ? paperEditor.snapshot() : List.of(), range.getStart(), range.getEnd());
        String text = paper ? "" : range.getLength() > 0 ? editor.getSelectedText() : document;
        String source = range.getLength() > 0 ? "当前选区" : "当前正文";
        if (aiPanel != null) {
            aiPanel.close();
        }
        formulaSuggestions.dismiss();
        aiPanel = new AIPanel(stage, new AIPanel.Context(snapshot, currentNote.title(), text, source, paperDraft),
                () -> matches(snapshot),
                (selected, scope, append, mock) -> saveExtraction(snapshot, paperDraft, selected, scope, append, mock),
                makeMock, preferMock, () -> showHelp(paper ? HelpWindow.Topic.PAPER : HelpWindow.Topic.READING));
        aiPanel.show();
    }

    private void openFormulaCompletion() {
        if (currentNote == null || folderBlocked) {
            return;
        }
        var target = captureFormula(false);
        if (target == null) {
            showMessage("请将光标放进公式", "在 $...$ 或 $$...$$ 内放置光标，再点击「补全当前公式」。");
            return;
        }
        var formula = target.formula().range();
        var input = new AIPanel.FormulaInput(target.document().substring(formula.start(), target.caret()),
                target.document().substring(target.caret(), formula.end()), formula.display(),
                (suggestion, mock) -> insertFormula(target, suggestion, mock));
        formulaSuggestions.dismiss();
        if (aiPanel != null) {
            aiPanel.close();
        }
        String range = formula.display() ? "独立公式" : "行内公式";
        aiPanel = new AIPanel(stage, new AIPanel.Context(target.snapshot(), currentNote.title(), "", range, null),
                () -> matchesFormula(target), input, makeMock, preferMock, () -> showHelp(HelpWindow.Topic.FORMULA));
        aiPanel.show();
    }

    private void triggerFormulaSuggestion() {
        if (aiPanel != null && aiPanel.isShowing()) {
            aiPanel.close();
        }
        formulaSuggestions.trigger();
    }

    private FormulaSuggestions.Target captureFormula(boolean nearby) {
        if (currentNote == null || folderBlocked || populating) {
            return null;
        }
        String document = editor.getText();
        int caret = editor.getCaretPosition();
        var formula = markdown.formulaContextAt(document, caret, nearby ? 400 : 0);
        if (formula.isEmpty()) {
            return null;
        }
        var selection = editor.getSelection();
        var snapshot = NoteSnapshot.capture(vaultSession, currentNote, editRevision, document,
                currentNote.isPaper() ? paperEditor.snapshot() : List.of(), selection.getStart(), selection.getEnd());
        return new FormulaSuggestions.Target(snapshot, formulaLocationRevision, document, caret, formula.get());
    }

    private boolean matchesFormula(FormulaSuggestions.Target target) {
        return matches(target.snapshot()) && target.locationRevision() == formulaLocationRevision;
    }

    private void insertFormula(FormulaSuggestions.Target target, String suggestion, boolean mock) throws IOException {
        if (!matchesFormula(target)
                || markdown.formulaAt(editor.getText(), editor.getCaretPosition()).filter(target.formula().range()::equals).isEmpty()) {
            throw new IOException("公式目标已变化，请重新发起补全。");
        }
        if (!repository.read(currentNote.path()).fingerprint().equals(target.snapshot().diskFingerprint())) {
            throw new IOException("磁盘上的笔记已修改，请重新打开笔记后再补全。");
        }
        editor.insertText(target.caret(), suggestion);
        editor.requestFocus();
        status.setText((mock ? "Mock · " : "") + "已插入草稿 · 请手动保存");
    }

    private void saveExtraction(NoteSnapshot snapshot, PaperData paperDraft, List<PaperTask.Suggestion> selected,
                                PaperTask.Scope scope, String append, boolean mock) throws IOException {
        if (!matches(snapshot)) {
            throw new IOException("原笔记版本已变化，请重新执行。");
        }
        var values = new EnumMap<PaperField, Object>(PaperField.class);
        var sources = new ArrayList<PaperSource>();
        for (var suggestion : selected) {
            if (suggestion.known() && suggestion.field() != PaperField.TITLE) {
                values.put(suggestion.field(), suggestion.value());
                sources.add(PaperSource.ai(suggestion.field(), suggestion.evidence(), mock));
            }
        }
        var paper = PaperField.merge(paperDraft, values, scope.key());
        String body = editor.getText();
        if (append != null) {
            body += "\n\n## AI 提取所用材料（" + scope + "）\n\n" + append + "\n";
        }
        finishSave(repository.savePaperExtraction(currentNote, body, paper, sources), true);
    }

    private void showPaperSources() {
        if (currentNote == null || !currentNote.isPaper() || folderBlocked) {
            return;
        }
        if (isDirty()) {
            showMessage("请先保存当前 Paper", "来源核验基于磁盘上已保存的论文信息。");
            return;
        }
        Note expected = currentNote;
        long sourceRevision = editRevision;
        long sourceSession = vaultSession;
        List<PaperSource> sources;
        try {
            sources = repository.paperSources(expected);
        } catch (IOException invalid) {
            showMessage("无法读取论文来源", invalid.getMessage());
            return;
        }
        var list = new ListView<>(javafx.collections.FXCollections.observableArrayList(sources));
        list.setId("paper-sources-list");
        list.setPlaceholder(new Label("暂无来源记录"));
        list.setPrefSize(570, 230);
        list.setCellFactory(ignored -> new ListCell<>() {
            @Override
            protected void updateItem(PaperSource source, boolean empty) {
                super.updateItem(source, empty);
                setWrapText(true);
                setText(empty || source == null ? null : source.field().label() + " · " + source.kind()
                        + " · " + (source.verified() ? "已核验" : "未核验") + "\n" + source.locator());
            }
        });
        var verify = new ButtonType("标记已核验", ButtonBar.ButtonData.OK_DONE);
        var dialog = new Dialog<ButtonType>();
        dialog.initOwner(stage);
        dialog.setTitle("论文来源");
        dialog.getDialogPane().setContent(new VBox(8, new Label("请核对选中来源和论文信息，再标记已核验。"), list));
        dialog.getDialogPane().getButtonTypes().addAll(verify, ButtonType.CLOSE);
        dialog.getDialogPane().lookupButton(verify).disableProperty().bind(Bindings.createBooleanBinding(() -> {
            PaperSource selection = list.getSelectionModel().getSelectedItem();
            return selection == null || selection.verified();
        }, list.getSelectionModel().selectedItemProperty()));
        if (dialog.showAndWait().orElse(ButtonType.CLOSE) == verify) {
            if (!expected.equals(currentNote) || sourceSession != vaultSession || sourceRevision != editRevision) {
                showMessage("论文已变化", "请重新打开来源列表进行核验。");
                return;
            }
            try {
                finishSave(repository.verifyPaperSource(expected, list.getSelectionModel().getSelectedItem()), false);
            } catch (IOException failure) {
                showMessage("未能保存核验状态", failure.getMessage());
            }
        }
    }

    private void replaceListedNote(Note saved) {
        var updated = new ArrayList<>(savedNotes);
        updated.removeIf(note -> note.path().equals(saved.path()));
        updated.add(saved);
        updated.sort(MarkdownNoteRepository.NOTE_ORDER);
        savedNotes = List.copyOf(updated);
        rebuildLinks();
        refreshVaultTree(currentNote == null ? selectedFolder : currentNote.path());
        refreshNoteList();
    }

    private void rebuildLinks() {
        indexGeneration++;
        try {
            var nextCatalog = new NoteCatalog(repository.root(), savedNotes);
            linkIndex = Objects.requireNonNull(indexBuilder.apply(nextCatalog, savedNotes));
            catalog = nextCatalog;
            indexStale = false;
        } catch (RuntimeException failure) {
            catalog = null;
            linkIndex = null;
            indexStale = true;
            status.setTooltip(new Tooltip("请从「笔记库 → 刷新笔记库」重建索引。"));
            showWorkspace();
        }
        updateRelationshipControls();
        if (!indexStale && view.getCenter() == graph) {
            graph.showGraph(vaultSession, indexGeneration, savedNotes, linkIndex);
        }
    }

    private void rebuildIndexFromDisk() {
        try {
            var scan = repository.scanWorkspace();
            savedNotes = scan.notes();
            folders = scan.folders();
            if (!folders.contains(selectedFolder)) {
                selectedFolder = repository.root();
            }
            showScanSummary(scan.problems());
            rebuildLinks();
            refreshVaultTree(currentNote == null ? selectedFolder : currentNote.path());
            refreshNoteList();
            showBacklinks();
        } catch (IOException failure) {
            status.setTooltip(new Tooltip("无法重读笔记库：" + failure.getMessage()));
        }
        refreshDraftStatus();
    }

    private void updateRelationshipControls() {
        boolean unavailable = folderBlocked || indexStale;
        graphButton.setDisable(unavailable);
        renameButton.setDisable(unavailable || currentNote == null);
        removeNoteItem.setDisable(unavailable || currentNote == null);
        restoreNoteItem.setDisable(unavailable);
        importMarkdownItem.setDisable(unavailable);
        backlinks.setDisable(unavailable);
    }

    private void toggleGraph() {
        if (indexStale || folderBlocked || linkIndex == null) {
            return;
        }
        if (view.getCenter() == graph) {
            showWorkspace();
        } else {
            graph.showGraph(vaultSession, indexGeneration, savedNotes, linkIndex);
            view.setCenter(graph);
            graphButton.setText("返回编辑");
        }
    }

    private void showWorkspace() {
        graph.leave();
        view.setCenter(workspace);
        graphButton.setText("图谱");
    }

    private void showBacklinks() {
        var sources = linkIndex == null || currentNote == null ? List.<Note>of() : linkIndex.backlinks(currentNote);
        backlinks.setText("引用此笔记" + (sources.isEmpty() ? "" : " · " + sources.size()));
        backlinkEntries.getChildren().clear();
        if (sources.isEmpty()) {
            var empty = new Label(indexStale ? "索引待重建" : "暂无反链");
            empty.getStyleClass().add("secondary");
            backlinkEntries.getChildren().add(empty);
        }
        for (Note source : sources) {
            var link = new Button(source.title());
            link.getStyleClass().add("backlink-button");
            link.setTooltip(new Tooltip(source.path().getFileName().toString()));
            link.setOnAction(event -> openNote(source));
            backlinkEntries.getChildren().add(link);
        }
    }

    private boolean confirmLeave() {
        if (!isDirty()) {
            return true;
        }
        var save = new ButtonType("保存", ButtonBar.ButtonData.YES);
        var discard = new ButtonType("放弃修改", ButtonBar.ButtonData.NO);
        var cancel = new ButtonType("继续编辑", ButtonBar.ButtonData.CANCEL_CLOSE);
        var prompt = new Alert(Alert.AlertType.CONFIRMATION, "当前笔记还有未保存的修改。", save, discard, cancel);
        prompt.initOwner(stage);
        prompt.setHeaderText(currentNote.title());
        var choice = prompt.showAndWait().orElse(cancel);
        return choice == discard || (choice == save && saveCurrentNote());
    }

    private void refreshPreview() {
        previewDelay.stop();
        String html = currentNote == null ? markdown.render("")
                : markdown.render(editor.getText(), repository.root(), currentNote.path());
        preview.getEngine().loadContent(html, "text/html");
    }

    private void connectPreviewLinks() {
        var document = preview.getEngine().getDocument();
        if (document == null) {
            return;
        }
        var anchors = document.getElementsByTagName("a");
        for (int index = 0; index < anchors.getLength(); index++) {
            var anchor = (Element) anchors.item(index);
            String target = anchor.getAttribute("data-linknote-target");
            ((EventTarget) anchor).addEventListener("click", event -> {
                event.preventDefault();
                if (!target.isBlank()) {
                    Platform.runLater(() -> {
                        if (document.equals(preview.getEngine().getDocument())) {
                            followLink(target);
                        }
                    });
                }
            }, false);
        }
    }

    private void followLink(String target) {
        if (folderBlocked) {
            return;
        }
        if (indexStale) {
            showMessage("索引待重建", "请从「笔记库 → 刷新笔记库」重建后再打开链接。");
            return;
        }
        var resolution = catalog.resolve(target);
        if (resolution.match() == NoteCatalog.Match.FOUND) {
            openNote(resolution.note());
        } else {
            showMessage("无法打开链接", "请检查目标笔记标题或链接写法。\n\n[[" + target + "]]");
        }
    }

    private void showMessage(String heading, String details) {
        var dialog = new Alert(Alert.AlertType.WARNING, details, ButtonType.OK);
        dialog.initOwner(stage);
        dialog.setTitle("LinkNote");
        dialog.setHeaderText(heading);
        dialog.setResizable(true);
        dialog.showAndWait();
    }
}
