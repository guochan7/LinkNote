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
import org.w3c.dom.Element;
import org.w3c.dom.events.EventTarget;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Objects;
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
    private List<Note> savedNotes = List.of();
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

    public LinkNoteApp() {
        this(MockAIClient::new, false);
    }

    LinkNoteApp(Function<String, AIClient> makeMock, boolean preferMock) {
        this(makeMock, preferMock, CodeEditorCompletion.defaultWordFile());
    }

    LinkNoteApp(Function<String, AIClient> makeMock, boolean preferMock, Path completionWordFile) {
        this.makeMock = makeMock;
        this.preferMock = preferMock;
        this.completionWordFile = completionWordFile;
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
        var toolbar = new HBox(9, brand, spacer, open, example, create, createPaper, renameButton, graphButton,
                aiMenu, imageMenu, saveButton, settings, help);
        toolbar.setAlignment(Pos.CENTER_LEFT);
        toolbar.getStyleClass().add("toolbar");

        var welcomeTitle = new Label("打开一篇 Markdown 笔记");
        welcomeTitle.getStyleClass().add("welcome-title");
        var hint = new Label("打开本地 .md 文件，或用上方的「打开示例」体验双链。");
        hint.getStyleClass().add("secondary");
        var welcomeOpen = button("打开文件", "welcome-open-button", this::chooseFile);
        welcomeOpen.getStyleClass().add("primary");
        var welcomeContent = new VBox(15, welcomeTitle, hint, welcomeOpen);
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
                    filename.setText(note.path().getFileName().toString());
                    snippet.setText(result.snippet());
                    snippet.setVisible(!result.snippet().isEmpty());
                    setGraphic(content);
                    setTooltip(new Tooltip(note.title() + "\n" + note.path()));
                }
            }
        });
        var library = section("笔记", folderLabel, searchRow, notes);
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
        var chooser = new FileChooser();
        chooser.setTitle("打开 Markdown 文件");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Markdown (*.md)", "*.md", "*.MD"));
        if (repository != null && Files.isDirectory(repository.root())) {
            chooser.setInitialDirectory(repository.root().toFile());
        }
        var file = chooser.showOpenDialog(stage);
        if (file != null) {
            openFile(file.toPath());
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
            var next = new MarkdownNoteRepository(path.getParent());
            if (!confirmRecovery(next)) {
                return;
            }
            var scan = next.scanFolder();
            Path selected = path.toRealPath();
            var note = scan.notes().stream().filter(item -> item.path().equals(selected)).findFirst();
            if (note.isEmpty()) {
                next.read(path);
                throw new IOException("文件无法在当前目录载入。请检查文件 UUID 是否重复。");
            }
            showFolder(next, scan.notes(), note.get(), scan.problems());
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
        Path directory = repository == null ? chooseNewNoteFolder() : repository.root();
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
            var next = new MarkdownNoteRepository(directory);
            if (!confirmRecovery(next)) {
                return;
            }
            var scan = next.scanFolder();
            Note created = paper ? next.createPaper(newTitle) : next.create(newTitle);
            var updated = new ArrayList<>(scan.notes());
            updated.add(created);
            updated.sort(MarkdownNoteRepository.NOTE_ORDER);
            showFolder(next, updated, created, scan.problems());
            status.setText("已新建 · " + created.path().getFileName());
            editor.requestFocus();
        } catch (IOException exception) {
            showMessage("无法新建笔记", exception.getMessage());
        }
    }

    private void chooseRename() {
        if (folderBlocked || !confirmLeave()) {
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
                plan.affectedFiles().stream().map(path -> path.getFileName().toString()).toList()));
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
            status.setText("已重命名 · " + plan.renamed().path().getFileName());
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
        if (repository != null && repository.root().equals(next.root())) {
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
        var scan = repository.scanFolder();
        Note selected = scan.notes().stream().filter(note -> note.id().equals(expected.id()) && note.path().equals(expected.path()))
                .findFirst().orElseThrow(() -> new IOException("找不到与笔记身份对应的文件。"));
        showFolder(repository, scan.notes(), selected, scan.problems());
    }

    private void blockFolder(String message) {
        folderBlocked = true;
        aiMenu.setDisable(true);
        imageMenu.setDisable(true);
        notifyAIOfChange();
        showWorkspace();
        renameButton.setDisable(true);
        graphButton.setDisable(true);
        saveButton.setDisable(true);
        notes.setDisable(true);
        searchField.setDisable(true);
        backlinks.setDisable(true);
        editor.setEditable(false);
        paperEditor.setDisable(true);
        status.setText(message);
    }

    private void showFolder(MarkdownNoteRepository next, List<Note> items, Note selected, List<String> problems) {
        boolean differentFolder = repository == null || !repository.root().equals(next.root());
        repository = next;
        vaultSession++;
        savedNotes = List.copyOf(items);
        folderBlocked = false;
        editor.setEditable(true);
        paperEditor.setDisable(false);
        notes.setDisable(false);
        searchField.setDisable(false);
        backlinks.setDisable(false);
        Path directory = next.root();
        String folder = directory.getFileName() == null ? directory.toString() : directory.getFileName().toString();
        folderLabel.setText(problems.isEmpty() ? folder : folder + " · " + problems.size() + " 篇未载入");
        folderLabel.setTooltip(new Tooltip(directory + (problems.isEmpty() ? "" : "\n" + String.join("\n", problems))));
        if (differentFolder) {
            searchField.clear();
        }
        showWorkspace();
        rebuildLinks();
        graphButton.setDisable(false);
        renameButton.setDisable(false);
        displayNote(selected);
        refreshNoteList();
    }

    private void openNote(Note listed) {
        if (folderBlocked) {
            return;
        }
        if (listed.path().equals(currentNote.path())) {
            selectCurrent();
            showWorkspace();
            return;
        }
        if (!confirmLeave()) {
            selectCurrent();
            return;
        }
        try {
            Note read = repository.read(listed.path());
            if (!read.id().equals(listed.id()) || !read.title().equals(listed.title())) {
                throw new IOException("标题或 UUID 已在外部更改，请用「打开文件」重新载入。");
            }
            if (!read.fingerprint().equals(listed.fingerprint())) {
                replaceListedNote(read);
            }
            showWorkspace();
            displayNote(read);
        } catch (IOException exception) {
            selectCurrent();
            showMessage("无法打开笔记", exception.getMessage());
        }
    }

    private void displayNote(Note note) {
        codeCompletion.dismiss();
        formulaSuggestions.dismiss();
        currentNote = note;
        editRevision++;
        aiMenu.setDisable(false);
        imageMenu.setDisable(false);
        extractItem.setDisable(!note.isPaper());
        sourcesItem.setDisable(!note.isPaper());
        populating = true;
        editor.setText(note.body());
        paperEditor.display(note.paper());
        title.setText(note.title());
        populating = false;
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
        if (!populating && currentNote != null && !folderBlocked) {
            boolean dirty = isDirty();
            saveButton.setDisable(!dirty);
            status.setTooltip(null);
            status.setText((dirty ? "未保存修改 · " : "已保存 · ") + currentNote.path().getFileName());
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
        } catch (IOException exception) {
            status.setText("保存失败，草稿仍在编辑区");
            showMessage("保存失败", exception.getMessage());
            return false;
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
        refreshNoteList();
    }

    private void rebuildLinks() {
        catalog = new NoteCatalog(repository.root(), savedNotes);
        linkIndex = new LinkIndex(catalog, savedNotes, markdown::wikiReferences);
        indexGeneration++;
        if (view.getCenter() == graph) {
            graph.showGraph(vaultSession, indexGeneration, savedNotes, linkIndex);
        }
    }

    private void toggleGraph() {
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
        var sources = linkIndex.backlinks(currentNote);
        backlinks.setText("引用此笔记" + (sources.isEmpty() ? "" : " · " + sources.size()));
        backlinkEntries.getChildren().clear();
        if (sources.isEmpty()) {
            var empty = new Label("暂无反链");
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
        preview.getEngine().loadContent(markdown.render(editor.getText(), repository.root(), currentNote.path()), "text/html");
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
