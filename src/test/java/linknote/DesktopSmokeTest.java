package linknote;

import javafx.application.Platform;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.MenuButton;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.TitledPane;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.web.WebView;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.stage.WindowEvent;
import linknote.ai.MockAIClient;
import linknote.links.LinkIndex;
import linknote.model.PaperField;
import linknote.model.PaperSource;
import linknote.search.NoteSearch;
import linknote.storage.MarkdownNoteRepository;
import linknote.storage.RenameInterruption;
import linknote.ui.AIPanel;
import linknote.ui.HelpWindow;
import linknote.ui.MarkdownPreview;
import linknote.ui.VaultTree;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Element;
import org.w3c.dom.events.DocumentEvent;
import org.w3c.dom.events.EventTarget;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.net.http.HttpTimeoutException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfSystemProperty(named = "linknote.desktopSmoke", matches = "true")
class DesktopSmokeTest {
    @TempDir
    Path vault;

    @Test
    void demonstratesNewNoteMathSearchNavigationRenameAndReopen() throws Exception {
        Path sample = Path.of("sample_vault", "notes");
        Path matrix = Files.copy(sample.resolve("matrix_blocking.md"), vault.resolve("matrix_blocking.md"));
        Path cache = Files.copy(sample.resolve("cache_locality.md"), vault.resolve("cache_locality.md"));
        var startup = new CompletableFuture<Void>();
        Platform.startup(() -> {
            Platform.setImplicitExit(false);
            startup.complete(null);
        });
        startup.get(15, TimeUnit.SECONDS);
        try {
            var app = testApp();
            Stage stage = onFx(() -> launch(app));
            verifyWelcomeHelp(stage);
            onFx(() -> {
                assertNotNull(stage.getScene().lookup("#welcome"));
                assertTrue(button(stage, "#save-button").isDisabled());
                assertTrue(button(stage, "#graph-button").isDisabled());
                button(stage, "#example-button").fire();
                assertEquals("矩阵分块", title(stage).getText());
                search(stage).setText("缓存");
                return null;
            });
            onFx(() -> {
                app.openFile(matrix);
                assertTrue(title(stage).getText().equals("矩阵分块"));
                assertTrue(search(stage).getText().isEmpty());
                verifyGraph(stage);
                verifySearch(stage);
                verifyLegacyRenameProtection(app, stage);
                app.openFile(matrix);
                return null;
            });
            onFx(() -> {
                var dialogAnswer = answerDialog("确定", dialog -> {
                    dialog.lookup(".text-field").requestFocus();
                    ((TextField) dialog.lookup(".text-field")).setText("演示笔记");
                });
                button(stage, "#new-button").fire();
                dialogAnswer.join();
                assertEquals("演示笔记", title(stage).getText());
                assertTrue(((TitledPane) stage.getScene().lookup("#backlinks")).isExpanded());
                editor(stage).setText("""
                        # 演示笔记

                        **加粗**，行内公式 $x^2$，错误公式 $\\notAnActualCommand$。

                        | 项目 | 值 |
                        | --- | --- |
                        | 行数 | 2 |

                        $$
                        \\sum_{i=1}^{n} i = \\frac{n(n+1)}{2}
                        $$

                        [[缓存局部性]]

                        HTML 代码示例 <code>[[缓存局部性]]</code>。

                        `[[代码不跳转]] $x$`
                        """);
                assertTrue(((Label) stage.getScene().lookup("#save-status")).getText().contains("未保存"));
                return null;
            });

            Path demo = vault.resolve("演示笔记.md");
            Path renamed = vault.resolve("locality.md");
            var originalId = new MarkdownNoteRepository(vault).read(cache).id();
            assertFalse(Files.readString(demo).contains("加粗"));
            await(() -> onFx(() -> Boolean.TRUE.equals(preview(stage).getEngine().executeScript("""
                    !!document.querySelector("table td")
                    && !!document.querySelector(".math-inline .katex")
                    && !!document.querySelector(".math-display .katex-display")
                    && document.querySelector(".math-error")?.textContent.includes("notAnActualCommand")
                    && !!document.querySelector("code")
                    && document.fonts.check("16px KaTeX_Main")
                    && document.querySelectorAll('[data-linknote-target="缓存局部性"]').length === 1
                    """))));

            onFx(() -> {
                button(stage, "#save-button").fire();
                assertTrue(button(stage, "#save-button").isDisabled());
                clickPreview(stage, "缓存局部性");
                return null;
            });
            assertTrue(Files.readString(demo).contains("加粗"));

            await(() -> onFx(() -> title(stage).getText().equals("缓存局部性")));
            onFx(() -> {
                fireBacklink(stage, "演示笔记");
                assertEquals("演示笔记", title(stage).getText());
                editor(stage).appendText("\n这段先保留在编辑区。");
                answerDialog("继续编辑", dialog -> {});
                stage.fireEvent(new WindowEvent(stage, WindowEvent.WINDOW_CLOSE_REQUEST));
                assertTrue(stage.isShowing());
                assertTrue(editor(stage).getText().contains("先保留"));
                search(stage).setText("时间局部性");
                assertEquals(List.of("缓存局部性"), resultTitles(searchResults(stage)));
                var discard = answerDialog("放弃修改", dialog -> {});
                searchResults(stage).getSelectionModel().selectFirst();
                discard.join();
                assertEquals("缓存局部性", title(stage).getText());

                var form = answerDialog("查看影响", dialog -> {
                    ((TextField) dialog.lookup("#rename-title")).setText("局部性");
                    ((TextField) dialog.lookup("#rename-filename")).setText("locality");
                });
                var confirmation = answerDialog("重命名", dialog -> {
                    assertEquals("确认重命名", dialog.getHeaderText());
                    var affected = (ListView<?>) dialog.lookup(".list-view");
                    assertTrue(affected.getItems().containsAll(java.util.List.of(
                            "cache_locality.md", "matrix_blocking.md", "演示笔记.md")));
                });
                button(stage, "#rename-button").fire();
                form.join();
                confirmation.join();
                assertEquals("局部性", title(stage).getText());
                assertEquals(List.of("局部性"), resultTitles(searchResults(stage)));
                button(stage, "#graph-button").fire();
                stage.getScene().getRoot().applyCss();
                assertEquals("3 篇笔记 · 2 条关联", ((Label) stage.getScene().lookup("#graph-summary")).getText());
                graphNode(stage, "局部性").fire();
                fireBacklink(stage, "演示笔记");
                return null;
            });
            String updatedDemo = Files.readString(demo);
            assertTrue(updatedDemo.contains("[[./locality]]"));
            assertTrue(updatedDemo.contains("<code>[[缓存局部性]]</code>"));
            assertFalse(updatedDemo.contains("先保留"));
            assertTrue(Files.readString(matrix).contains("`[[缓存局部性]]`"));
            assertFalse(Files.exists(cache));
            var renamedNote = new MarkdownNoteRepository(vault).read(renamed);
            assertEquals("局部性", renamedNote.title());
            assertEquals(originalId, renamedNote.id());

            onFx(() -> {
                app.openFile(demo);
                editor(stage).appendText("\n\n[[未创建]]\n");
                return null;
            });
            await(() -> onFx(() -> previewLink(stage, "未创建") != null));
            CompletableFuture<Void> invalidLink = onFx(() -> {

                clickPreview(stage, "未创建");
                return answerDialog("确定", dialog -> assertEquals("无法打开链接", dialog.getHeaderText()));
            });
            invalidLink.get(10, TimeUnit.SECONDS);

            onFx(() -> {
                answerDialog("保存", dialog -> {});
                stage.fireEvent(new WindowEvent(stage, WindowEvent.WINDOW_CLOSE_REQUEST));
                assertFalse(stage.isShowing());
                return null;
            });

            var reopened = testApp();
            Stage restarted = onFx(() -> launch(reopened));
            onFx(() -> {
                assertNotNull(restarted.getScene().lookup("#welcome"));
                reopened.openFile(demo);
                restarted.getScene().getRoot().applyCss();
                restarted.getScene().getRoot().layout();
                assertEquals("演示笔记", title(restarted).getText());
                assertTrue(editor(restarted).getText().contains("[[./locality]]"));
                return null;
            });
            await(() -> onFx(() -> previewLink(restarted, "./locality") != null));
            onFx(() -> {
                clickPreview(restarted, "./locality");
                return null;
            });
            await(() -> onFx(() -> title(restarted).getText().equals("局部性")));
            onFx(() -> {
                fireBacklink(restarted, "演示笔记");
                assertEquals("演示笔记", title(restarted).getText());
                restarted.close();
                return null;
            });
            verifyPaperAndPortableImage();
            verifyImageSharing();
            verifyEditorCodeCompletion();
            verifyVaultManagementAndSaveRecovery();
            verifyMarkdownImport();
            verifyRecoveryAfterProcessExit();
            verifyCustomCompletion();
            verifyAIFlows();
            verifyWriting();
            verifyFormulaCompletion();
            verifyWholeFormula();
            verifyRepeatedFormulaAndConflict();
            if (Boolean.getBoolean("linknote.liveRevision")) {
                verifyLiveRevision();
            }
            if (Boolean.getBoolean("linknote.liveFormula")) {
                verifyLiveFormulaCompletion();
            }
        } finally {
            Platform.exit();
        }
    }

    private void verifyVaultManagementAndSaveRecovery() throws Exception {
        Path emptyRoot = Files.createDirectory(vault.resolve("空笔记库"));
        Path root = Files.createDirectory(vault.resolve("整库联动"));
        var repository = new MarkdownNoteRepository(root);
        var source = repository.create("来源");
        repository.save(source, source.title(), "[[目标]]");
        Path attachments = Files.createDirectory(root.resolve("assets"));
        Files.writeString(attachments.resolve("隐藏附件.md"), "不应进入目录树");
        var indexFailures = new AtomicInteger();
        var markdown = new MarkdownPreview();
        var app = new LinkNoteApp(MockAIClient::new, true, root.resolve(".linknote/words.json"), (catalog, notes) -> {
            if (indexFailures.getAndUpdate(count -> Math.max(0, count - 1)) > 0) {
                throw new IllegalStateException("测试索引暂时无法构建");
            }
            return new LinkIndex(catalog, notes, markdown::wikiReferences);
        });
        Stage stage = onFx(() -> {
            var window = launch(app);
            app.openVault(emptyRoot);
            var emptyTree = (VaultTree) window.getScene().lookup("#vault-tree");
            assertEquals(emptyRoot, emptyTree.getRoot().getValue().path());
            assertTrue(emptyTree.getRoot().getChildren().isEmpty());
            assertTrue(button(window, "#save-button").isDisabled());
            app.openVault(root);
            var tree = (VaultTree) window.getScene().lookup("#vault-tree");
            assertEquals(List.of("来源"), tree.getRoot().getChildren().stream().map(item -> item.getValue().toString()).toList());
            var folder = answerDialog("确定", dialog -> ((TextField) dialog.lookup(".text-field")).setText("资料"));
            vaultAction(window, "新建文件夹");
            folder.join();
            assertEquals(root.resolve("资料"), tree.getSelectionModel().getSelectedItem().getValue().path());
            var name = answerDialog("确定", dialog -> ((TextField) dialog.lookup(".text-field")).setText("目标"));
            button(window, "#new-paper-button").fire();
            name.join();
            assertEquals("目标", title(window).getText());
            return window;
        });
        Path target = root.resolve("资料/目标.md");
        var original = repository.read(target);
        assertTrue(original.isPaper());
        onFx(() -> {
            fireBacklink(stage, "来源");
            assertEquals("来源", title(stage).getText());
            return null;
        });
        await(() -> onFx(() -> previewLink(stage, "目标") != null));
        onFx(() -> {
            clickPreview(stage, "目标");
            return null;
        });
        await(() -> onFx(() -> title(stage).getText().equals("目标")));
        onFx(() -> {
            var rename = answerDialog("查看影响", dialog -> {
                ((TextField) dialog.lookup("#rename-title")).setText("项目资料");
                ((TextField) dialog.lookup("#rename-filename")).setText("project");
            });
            var confirm = answerDialog("重命名", dialog -> assertEquals("确认重命名", dialog.getHeaderText()));
            button(stage, "#rename-button").fire();
            rename.join();
            confirm.join();
            return null;
        });
        Path renamed = target.resolveSibling("project.md");
        assertEquals(original.id(), repository.read(renamed).id());
        assertEquals("[[./资料/project]]", repository.read(source.path()).body());
        onFx(() -> {
            var remove = answerDialog("移入恢复区", dialog -> assertTrue(dialog.getContentText().contains("来源.md")));
            vaultAction(stage, "删除当前笔记");
            remove.join();
            button(stage, "#graph-button").fire();
            assertEquals("1 篇笔记 · 0 条关联", ((Label) stage.getScene().lookup("#graph-summary")).getText());
            button(stage, "#graph-button").fire();
            return null;
        });
        assertFalse(Files.exists(renamed));
        assertFalse(repository.scan().ids().contains(original.id()));
        onFx(() -> {
            var restore = answerDialog("确定", dialog -> assertEquals("选择要恢复到原位置的笔记", dialog.getHeaderText()));
            vaultAction(stage, "恢复已删除笔记");
            restore.join();
            assertEquals("项目资料", title(stage).getText());
            fireBacklink(stage, "来源");
            editor(stage).setText("编辑器的草稿");
            return null;
        });
        assertEquals(original.id(), repository.read(renamed).id());
        var unchanged = repository.read(source.path());
        repository.save(unchanged, unchanged.title(), "磁盘上的新内容");
        onFx(() -> {
            var copy = answerDialog("另存草稿副本", dialog -> assertEquals("保存失败", dialog.getHeaderText()));
            button(stage, "#save-button").fire();
            copy.join();
            assertEquals("编辑器的草稿", editor(stage).getText());
            assertTrue(title(stage).getText().endsWith("（副本）"));
            return null;
        });
        assertEquals("磁盘上的新内容", repository.read(source.path()).body());
        var copy = repository.scan().notes().stream().filter(note -> note.title().endsWith("（副本）")).findFirst().orElseThrow();
        assertNotEquals(source.id(), copy.id());
        assertEquals("编辑器的草稿", copy.body());

        repository.save(copy, copy.title(), "副本磁盘版");
        onFx(() -> {
            editor(stage).setText("试图覆盖副本");
            var reload = answerDialog("重新加载磁盘版", dialog -> assertEquals("保存失败", dialog.getHeaderText()));
            button(stage, "#save-button").fire();
            reload.join();
            assertEquals("副本磁盘版", editor(stage).getText());
            editor(stage).setText("写入已完成，但索引尚未刷新");
            indexFailures.set(2);
            button(stage, "#save-button").fire();
            var status = (Label) stage.getScene().lookup("#save-status");
            assertTrue(status.getText().startsWith("已保存"));
            assertTrue(status.getText().contains("索引待重建"));
            assertTrue(button(stage, "#graph-button").isDisabled());
            assertTrue(button(stage, "#rename-button").isDisabled());
            return null;
        });
        assertEquals("写入已完成，但索引尚未刷新", repository.read(copy.path()).body());
        await(() -> indexFailures.get() == 0);
        onFx(() -> {
            vaultAction(stage, "刷新笔记库");
            assertFalse(button(stage, "#graph-button").isDisabled());
            search(stage).setText("索引尚未刷新");
            assertEquals(List.of(copy.title()), resultTitles(searchResults(stage)));
            stage.close();
            return null;
        });
    }

    private void verifyMarkdownImport() throws Exception {
        Path root = Files.createDirectory(vault.resolve("导入笔记库"));
        var repository = new MarkdownNoteRepository(root);
        var sourceNote = repository.create("阅读清单");
        repository.save(sourceNote, sourceNote.title(), "[[算法]]");
        Path downloaded = Files.createDirectory(vault.resolve("下载"));
        Path source = downloaded.resolve("算法.md");
        Path conflict = downloaded.resolve("冲突.md");
        String body = "# 排序\n\n外部导入测试";
        Files.writeString(source, body);
        Files.writeString(conflict, "---\nid: foreign-1\n---\n内容");
        var app = testApp();
        Stage stage = onFx(() -> {
            var window = launch(app);
            app.openVault(root);
            assertFalse(vaultMenuItem(window, "导入 Markdown").isDisable());
            var cancel = answerDialog("取消", dialog -> {
                assertEquals("导入预检 · 算法", dialog.getHeaderText());
                assertEquals(body, ((TextArea) dialog.lookup("#import-markdown-preview")).getText());
            });
            app.importMarkdown(source);
            cancel.join();
            assertEquals(sourceNote.title(), title(window).getText());
            return window;
        });
        Path importedPath = root.resolve("算法.md");
        assertFalse(Files.exists(importedPath));
        onFx(() -> {
            var confirm = answerDialog("确认导入", dialog -> assertEquals("导入预检 · 算法", dialog.getHeaderText()));
            app.importMarkdown(source);
            confirm.join();
            assertEquals("算法", title(stage).getText());
            assertEquals(body, editor(stage).getText());
            search(stage).setText("外部导入测试");
            assertEquals(List.of("算法"), resultTitles(searchResults(stage)));
            button(stage, "#graph-button").fire();
            assertGraphSummary(stage, 1);
            button(stage, "#graph-button").fire();
            search(stage).clear();
            return null;
        });
        var imported = repository.read(importedPath);
        assertTrue(imported.yaml().contains(imported.id().toString()));
        assertEquals(body, Files.readString(source));
        onFx(() -> {
            var warning = answerDialog("确定", dialog -> {
                assertEquals("无法导入 Markdown", dialog.getHeaderText());
                assertTrue(dialog.getContentText().contains("冲突.md"));
                assertTrue(dialog.getContentText().contains("id"));
            });
            app.importMarkdown(conflict);
            warning.join();
            assertEquals("算法", title(stage).getText());
            var rename = answerDialog("查看影响", dialog -> {
                ((TextField) dialog.lookup("#rename-title")).setText("排序算法");
                ((TextField) dialog.lookup("#rename-filename")).setText("sort");
            });
            var confirm = answerDialog("重命名", dialog -> assertEquals("确认重命名", dialog.getHeaderText()));
            button(stage, "#rename-button").fire();
            rename.join();
            confirm.join();
            stage.close();
            return null;
        });
        assertFalse(Files.exists(root.resolve("冲突.md")));
        assertEquals(imported.id(), repository.read(root.resolve("sort.md")).id());
        assertEquals("[[./sort]]", repository.read(sourceNote.path()).body());
        onFx(() -> {
            var reopened = testApp();
            var window = launch(reopened);
            reopened.openVault(root);
            reopened.openFile(root.resolve("sort.md"));
            fireBacklink(window, "阅读清单");
            assertEquals("[[./sort]]", editor(window).getText());
            window.close();
            return null;
        });
    }

    private void verifyRecoveryAfterProcessExit() throws Exception {
        Path root = Files.createDirectory(vault.resolve("进程中断恢复"));
        Path source = Files.createDirectory(root.resolve("refs")).resolve("source.md");
        Path paper = Files.createDirectory(root.resolve("papers")).resolve("paper.md");
        Files.writeString(source, "[[./papers/paper]]");
        Files.writeString(paper, "目标正文");
        var child = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")),
                RenameInterruption.class.getName(), root.toString()).redirectErrorStream(true).start();
        try {
            assertTrue(child.waitFor(15, TimeUnit.SECONDS), "子进程未在首次写入后退出");
            assertEquals(0, child.exitValue(), new String(child.getInputStream().readAllBytes()));
        } finally {
            if (child.isAlive()) {
                child.destroyForcibly();
            }
        }
        assertEquals("[[./papers/next]]", Files.readString(source));
        onFx(() -> {
            var app = testApp();
            var stage = launch(app);
            var recover = answerDialog("尝试恢复", dialog -> assertEquals("发现未完成的重命名", dialog.getHeaderText()));
            app.openVault(root);
            recover.join();
            assertEquals("paper", title(stage).getText());
            fireBacklink(stage, "source");
            assertEquals("[[./papers/paper]]", editor(stage).getText());
            stage.close();
            return null;
        });
        assertEquals("[[./papers/paper]]", Files.readString(source));
        assertEquals("目标正文", Files.readString(paper));
        assertFalse(Files.exists(paper.resolveSibling("next.md")));
    }

    private static void vaultAction(Stage stage, String caption) {
        vaultMenuItem(stage, caption).fire();
    }

    private static javafx.scene.control.MenuItem vaultMenuItem(Stage stage, String caption) {
        return ((MenuButton) stage.getScene().lookup("#vault-menu")).getItems().stream()
                .filter(item -> item.getText().equals(caption)).findFirst().orElseThrow();
    }

    private void verifyEditorCodeCompletion() throws Exception {
        Path directory = Files.createDirectory(vault.resolve("离线代码练习"));
        var repository = new MarkdownNoteRepository(directory);
        var note = repository.create("代码练习");
        var other = repository.create("另一篇");
        var app = testApp();
        Stage stage = onFx(() -> {
            var window = launch(app);
            app.openFile(note.path());
            window.getScene().getRoot().applyCss();
            window.getScene().getRoot().layout();
            editor(window).requestFocus();
            return window;
        });
        TextArea area = onFx(() -> editor(stage));
        await(() -> onFx(area::isFocused));
        onFx(() -> {
            placeCaret(area, "~~~java\n    sout│ // 保留\n~~~");
            area.fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED, KeyEvent.CHAR_UNDEFINED, "", KeyCode.SPACE,
                    false, true, false, false));
            assertNotNull(visibleCompletion());
            press(area, KeyCode.TAB);
            assertEquals("~~~java\n    System.out.println(); // 保留\n~~~", area.getText());
            assertEquals(area.getText().indexOf(')'), area.getCaretPosition());
            return null;
        });
        completeInEditor(area, "c", "", "dou", " count = 2;", "double", false);
        completeInEditor(area, "cpp", "", "std::co", " << total_count;", "std::cout", false);
        completeInEditor(area, "java", "", "Math.ma", "(1, 3);", "Math.max", false);
        completeInEditor(area, "python", "    price_total = 2\n", "pri", "(price_total)", "print", true);
        completeInEditor(area, "js", "", "console.lo", "(message);", "console.log", false);

        onFx(() -> {
            placeCaret(area, "普通段落 │\n\n行内 \u0060\u0060");
            type(area, "(");
            assertEquals("普通段落 (\n\n行内 \u0060\u0060", area.getText());
            placeCaret(area, "行内 \u0060│\u0060");
            type(area, "(");
            assertEquals("行内 \u0060(\u0060", area.getText());
            placeCaret(area, "普通段落 pr│");
            type(area, "i");
            return null;
        });
        onFx(() -> {
            assertNull(visibleCompletion());
            assertEquals("普通段落 pri", area.getText());
            placeCaret(area, "~~~python\npr│\n~~~");
            type(area, "i");
            return null;
        });
        await(() -> onFx(() -> visibleCompletion() != null));
        onFx(() -> {
            press(area, KeyCode.ESCAPE);
            assertNull(visibleCompletion());
            assertEquals("~~~python\npri\n~~~", area.getText());
            placeCaret(area, "~~~python\npr│\n~~~");
            type(area, "i");
            return null;
        });
        await(() -> onFx(() -> visibleCompletion() != null));
        onFx(() -> {
            press(area, KeyCode.LEFT);
            assertNull(visibleCompletion());
            assertEquals("~~~python\npri\n~~~", area.getText());
            placeCaret(area, "~~~python\npr│\n~~~");
            type(area, "i");
            return null;
        });
        await(() -> onFx(() -> visibleCompletion() != null));
        onFx(() -> {
            button(stage, "#save-button").fire();
            app.openFile(other.path());
            assertNull(visibleCompletion());
            assertEquals("", area.getText());
            app.openFile(note.path());
            area.requestFocus();
            return null;
        });
        await(() -> onFx(area::isFocused));
        completeInEditor(area, "", "    total_count = 1\n", "tot", "", "total_count", false);
        String savedText = onFx(() -> {
            type(area, "(");
            assertEquals(')', area.getText().charAt(area.getCaretPosition()));
            int afterOpen = area.getCaretPosition();
            type(area, "\"");
            assertEquals('"', area.getText().charAt(area.getCaretPosition()));
            type(area, "\"");
            type(area, ")");
            assertEquals(afterOpen + 3, area.getCaretPosition());
            press(area, KeyCode.ENTER);
            type(area, "[");
            type(area, "]");
            String body = "~~~\n    total_count = 1\n    total_count(\"\")\n    []\n~~~";
            assertEquals(body, area.getText());
            assertFalse(button(stage, "#save-button").isDisabled());
            button(stage, "#save-button").fire();
            assertTrue(button(stage, "#save-button").isDisabled());
            stage.close();
            return body;
        });
        assertEquals(savedText, repository.read(note.path()).body());
        var reopened = testApp();
        Stage window = onFx(() -> {
            var fresh = launch(reopened);
            reopened.openFile(note.path());
            fresh.getScene().getRoot().applyCss();
            fresh.getScene().getRoot().layout();
            assertEquals(savedText, editor(fresh).getText());
            return fresh;
        });
        await(() -> onFx(() -> renderedText(window, "#note-preview", "pre code").contains("total_count")));
        onFx(() -> {
            window.close();
            return null;
        });
    }

    private static void completeInEditor(TextArea area, String language, String previous, String prefix,
                                         String suffix, String expected, boolean useDown) throws Exception {
        String blockStart = "~~~" + language + "\n" + previous + "    ";
        onFx(() -> {
            placeCaret(area, blockStart + prefix.substring(0, prefix.length() - 1) + "│" + suffix + "\n~~~");
            type(area, prefix.substring(prefix.length() - 1));
            return null;
        });
        await(() -> onFx(() -> visibleCompletion() != null));
        onFx(() -> {
            assertTrue(area.isFocused());
            if (useDown) {
                press(area, KeyCode.DOWN);
                press(area, KeyCode.UP);
                press(area, KeyCode.DOWN);
            }
            press(area, KeyCode.TAB);
            assertNull(visibleCompletion());
            assertEquals(blockStart + expected + suffix + "\n~~~", area.getText());
            assertEquals(blockStart.length() + expected.length(), area.getCaretPosition());
            return null;
        });
    }

    private static ListView<?> visibleCompletion() {
        return Window.getWindows().stream().filter(Window::isShowing)
                .map(window -> window.getScene().lookup("#code-completion-candidates"))
                .filter(ListView.class::isInstance).map(view -> (ListView<?>) view).findFirst().orElse(null);
    }

    private static void placeCaret(TextArea area, String marked) {
        area.setText(marked.replace("│", ""));
        area.positionCaret(marked.indexOf('│'));
    }

    private static void type(TextArea area, String text) {
        area.fireEvent(new KeyEvent(KeyEvent.KEY_TYPED, text, "", KeyCode.UNDEFINED, false, false, false, false));
    }

    private static void press(TextArea area, KeyCode code) {
        area.fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED, KeyEvent.CHAR_UNDEFINED, "", code, false, false, false, false));
    }

    private void verifyCustomCompletion() throws Exception {
        Path directory = Files.createDirectory(vault.resolve("自定义词表"));
        Path config = directory.resolve("completion_words.json");
        var repository = new MarkdownNoteRepository(directory);
        var note = repository.create("词表练习");
        var app = new LinkNoteApp(MockAIClient::new, false, config);
        Stage stage = onFx(() -> {
            var window = launch(app);
            var dialog = openCompletionSettings(window);
            var languages = (ComboBox<?>) dialog.lookup("#completion-languages");
            languages.getSelectionModel().select(3);
            var words = (ListView<?>) dialog.lookup("#completion-words");
            assertTrue(words.getItems().contains("print"));
            var input = (TextField) dialog.lookup("#completion-word");
            input.setText("np.linspace");
            ((Button) dialog.lookup("#completion-add")).fire();
            assertTrue(words.getItems().contains("np.linspace"));
            words.getSelectionModel().select(words.getItems().indexOf("np.linspace"));
            input.setText("np.logspace");
            ((Button) dialog.lookup("#completion-edit")).fire();
            assertTrue(words.getItems().contains("np.logspace"));
            assertFalse(words.getItems().contains("np.linspace"));
            words.getSelectionModel().select(words.getItems().indexOf("print"));
            ((Button) dialog.lookup("#completion-delete")).fire();
            assertFalse(words.getItems().contains("print"));
            ((Button) dialog.lookupButton(ButtonType.CLOSE)).fire();
            app.openFile(note.path());
            window.getScene().getRoot().applyCss();
            window.getScene().getRoot().layout();
            editor(window).requestFocus();
            return window;
        });
        TextArea area = onFx(() -> editor(stage));
        await(() -> onFx(area::isFocused));
        completeInEditor(area, "py", "", "np.lo", "(0, 2)", "np.logspace", false);
        onFx(() -> {
            button(stage, "#save-button").fire();
            stage.close();
            return null;
        });
        assertTrue(repository.read(note.path()).body().contains("np.logspace(0, 2)"));
        var restarted = new LinkNoteApp(MockAIClient::new, false, config);
        onFx(() -> {
            var window = launch(restarted);
            var dialog = openCompletionSettings(window);
            ((ComboBox<?>) dialog.lookup("#completion-languages")).getSelectionModel().select(3);
            var words = (ListView<?>) dialog.lookup("#completion-words");
            assertTrue(words.getItems().contains("np.logspace"));
            assertFalse(words.getItems().contains("print"));
            ((Button) dialog.lookupButton(ButtonType.CLOSE)).fire();
            window.close();
            return null;
        });
    }

    private static DialogPane openCompletionSettings(Stage stage) {
        var menu = (MenuButton) stage.getScene().lookup("#settings-menu");
        menu.getItems().getFirst().fire();
        return Window.getWindows().stream().filter(Window::isShowing).map(Window::getScene)
                .filter(java.util.Objects::nonNull).map(scene -> scene.getRoot())
                .filter(DialogPane.class::isInstance).map(DialogPane.class::cast)
                .filter(pane -> pane.lookup("#completion-languages") != null)
                .findFirst().orElseThrow();
    }

    private void verifyImageSharing() throws Exception {
        Path directory = Files.createDirectory(vault.resolve("图片分享原库"));
        Path before = Files.createDirectory(vault.resolve("发送者 A")).resolve("plot.png");
        Path after = Files.createDirectory(vault.resolve("发送者 B")).resolve("plot.png");
        assertTrue(ImageIO.write(new BufferedImage(7, 5, BufferedImage.TYPE_INT_RGB), "png", before.toFile()));
        assertTrue(ImageIO.write(new BufferedImage(9, 5, BufferedImage.TYPE_INT_RGB), "png", after.toFile()));
        var repository = new MarkdownNoteRepository(directory);
        var note = repository.create("图片实验");
        Path zip = vault.resolve("单篇 分享.zip");
        var app = testApp();
        Stage stage = onFx(() -> launch(app));
        onFx(() -> {
            assertTrue(stage.getScene().lookup("#image-menu").isDisabled());
            app.openFile(note.path());
            stage.getScene().getRoot().applyCss();
            var images = (MenuButton) stage.getScene().lookup("#image-menu");
            assertFalse(images.isDisabled());
            assertEquals("插入图片", images.getItems().getFirst().getText());
            assertEquals("导出单篇分享包", images.getItems().get(1).getText());
            images.getItems().get(2).fire();
            var help = visibleHelp();
            assertEquals(HelpWindow.Topic.IMAGES, activeHelpTopic(help));
            help.close();

            editor(stage).setText("# 图片实验\n\n第一张：");
            editor(stage).positionCaret(editor(stage).getLength());
            app.insertImage(before);
            editor(stage).appendText("\n\n第二张：");
            editor(stage).positionCaret(editor(stage).getLength());
            app.insertImage(after);
            assertTrue(editor(stage).getText().contains("第二张：![plot](assets/"));
            assertFalse(button(stage, "#save-button").isDisabled());
            return null;
        });
        await(() -> onFx(() -> showsTwoImages(stage)));
        assertEquals("", repository.read(note.path()).body());
        onFx(() -> {
            var cancel = answerDialog("取消", dialog -> assertEquals("图片实验", dialog.getHeaderText()));
            app.exportShare(zip);
            cancel.join();
            assertTrue(editor(stage).getText().contains("第一张："));
            assertFalse(button(stage, "#save-button").isDisabled());
            return null;
        });
        assertFalse(Files.exists(zip));
        onFx(() -> {
            var save = answerDialog("保存并导出", dialog -> assertEquals("图片实验", dialog.getHeaderText()));
            app.exportShare(zip);
            save.join();
            assertTrue(((Label) stage.getScene().lookup("#save-status")).getText().contains("2 张图片"));
            assertTrue(button(stage, "#save-button").isDisabled());
            return null;
        });
        var saved = repository.read(note.path());
        assertEquals(note.id(), saved.id());
        assertEquals(2, new linknote.ui.MarkdownPreview().imageReferences(saved.body()).size());
        onFx(() -> {
            app.openFile(note.path());
            assertEquals(saved.body(), editor(stage).getText());
            return null;
        });
        await(() -> onFx(() -> showsTwoImages(stage)));
        byte[] originalZip = Files.readAllBytes(zip);
        Path removed;
        try (var files = Files.list(directory.resolve("assets"))) {
            var assets = files.sorted().toList();
            assertEquals(2, assets.size());
            removed = assets.getFirst();
        }
        boolean removedFirstImage = ImageIO.read(removed.toFile()).getWidth() == 7;
        Files.delete(removed);
        onFx(() -> {
            app.openFile(note.path());
            var rejected = answerDialog("确定", dialog -> {
                assertEquals("无法导出分享包", dialog.getHeaderText());
                assertTrue(dialog.getContentText().contains(removed.getFileName().toString()));
            });
            app.exportShare(zip);
            rejected.join();
            return null;
        });
        await(() -> onFx(() -> renderedText(stage, "#note-preview", ".image-unavailable")
                .contains(removed.getFileName().toString())));
        assertArrayEquals(originalZip, Files.readAllBytes(zip));
        assertEquals(saved, repository.read(note.path()));
        Path repaired = vault.resolve("修复后.zip");
        onFx(() -> {
            String brokenReference = "![plot](assets/" + removed.getFileName() + ")";
            var editor = editor(stage);
            int start = editor.getText().indexOf(brokenReference);
            assertTrue(start >= 0);
            editor.selectRange(start, start + brokenReference.length());
            app.insertImage(removedFirstImage ? before : after);
            assertFalse(editor.getText().contains(brokenReference));
            button(stage, "#save-button").fire();
            assertTrue(button(stage, "#save-button").isDisabled());
            app.exportShare(repaired);
            return null;
        });
        await(() -> onFx(() -> showsTwoImages(stage)));
        assertTrue(Files.isRegularFile(repaired));
        onFx(() -> {
            stage.close();
            return null;
        });
        Files.move(directory, vault.resolve("原库 已隔离"));
        Path received = Files.createDirectory(vault.resolve("收件人 中文目录"));
        try (var archive = new ZipFile(zip.toFile())) {
            assertEquals(3, archive.size());
            for (var entry : archive.stream().toList()) {
                Path path = received.resolve(entry.getName()).normalize();
                assertTrue(path.startsWith(received));
                Files.createDirectories(path.getParent());
                try (var contents = archive.getInputStream(entry)) {
                    Files.copy(contents, path);
                }
            }
        }
        String shared = Files.readString(received.resolve("note.md"));
        assertTrue(shared.startsWith("# 图片实验\n"));
        assertFalse(shared.contains("schema_version:"));
        var receiver = testApp();
        Stage opened = onFx(() -> {
            var window = launch(receiver);
            receiver.openFile(received.resolve("note.md"));
            return window;
        });
        await(() -> onFx(() -> showsTwoImages(opened)
                && renderedText(opened, "#note-preview", "h1").equals("图片实验")));
        onFx(() -> {
            opened.close();
            return null;
        });
    }

    private static boolean showsTwoImages(Stage stage) {
        return Boolean.TRUE.equals(preview(stage).getEngine().executeScript("""
                Array.from(document.images || [], image => image.naturalWidth).join(',') === '7,9'
                """));
    }

    private record AIRequest(String prompt, CompletableFuture<String> answer) { }

    private LinkNoteApp controlledAI(LinkedBlockingQueue<AIRequest> requests) {
        return controlledAI(requests, testWordFile());
    }

    private LinkNoteApp controlledAI(LinkedBlockingQueue<AIRequest> requests, Path wordFile) {
        return new LinkNoteApp(ignored -> (prompt, limit) -> {
            var delayed = new CompletableFuture<String>() {
                @Override
                public boolean cancel(boolean interrupt) {
                    return false;
                }
            };
            requests.add(new AIRequest(prompt, delayed));
            return delayed;
        }, true, wordFile);
    }

    private void verifyAIFlows() throws Exception {
        Path folder = Files.createDirectory(vault.resolve("paper-ai"));
        var repository = new MarkdownNoteRepository(folder);
        var note = repository.create("阅读清单");
        String selectedMarkdown = "**仅阅读选区。**";
        String noteBody = selectedMarkdown + "未发送的正文。参见 [[采样论文]]";
        repository.save(note, note.title(), noteBody);
        var paper = repository.createPaper("采样论文");
        var manual = PaperField.merge(paper.paper(), Map.of(PaperField.AUTHORS, List.of("人工作者")), null);
        String paperBody = "个人阅读笔记，引用 [[阅读清单]]。";
        repository.save(paper, paper.title(), paperBody, manual);
        var requests = new LinkedBlockingQueue<AIRequest>();
        var app = controlledAI(requests);
        Stage stage = onFx(() -> launch(app));
        AIPanel reading = onFx(() -> {
            app.openFile(note.path());
            stage.getScene().getRoot().applyCss();
            editor(stage).selectRange(0, selectedMarkdown.length());
            var panel = openAIPanel(stage, 0);
            assertEquals("预览", materialTabs(panel).getSelectionModel().getSelectedItem().getText());
            button(panel, "#ai-help").fire();
            var help = visibleHelp();
            assertEquals(HelpWindow.Topic.READING, activeHelpTopic(help));
            help.close();
            assertTrue(requests.isEmpty());
            return panel;
        });
        await(() -> onFx(() -> renderedText(reading, "#ai-material-preview", "strong").equals("仅阅读选区。")));
        onFx(() -> {
            materialTabs(reading).getSelectionModel().select(1);
            assertEquals(selectedMarkdown, rawMaterial(reading).getText());
            assertFalse(rawMaterial(reading).isEditable());
            materialTabs(reading).getSelectionModel().select(0);
            button(reading, "#ai-send").fire();
            return null;
        });
        var summary = takeRequest(requests);
        assertTrue(summary.prompt().contains(selectedMarkdown));
        assertFalse(summary.prompt().contains("未发送的正文"));
        assertTrue(summary.prompt().contains("沿用材料的主要叙述语言"));
        assertTrue(summary.prompt().contains("行内公式用 $...$，独立公式用 $$...$$"));
        summary.answer().complete("# 要点\n\n- **仅阅读选区。** 行内公式 $b^2$。");
        await(() -> onFx(() -> renderedText(reading, "#ai-summary", "li strong").equals("仅阅读选区。")
                && renderedText(reading, "#ai-summary", ".katex annotation").equals("b^2")));
        assertEquals(noteBody, repository.read(note.path()).body());
        onFx(() -> {
            assertTrue(((Label) reading.getScene().lookup("#ai-status")).getText().contains("Mock"));
            button(reading, "#ai-send").fire();
            button(reading, "#ai-cancel").fire();
            return null;
        });
        takeRequest(requests).answer().complete("取消后晚到的回答");
        onFx(() -> {
            assertNull(reading.getScene().lookup("#ai-summary"));
            assertEquals("已取消。", ((Label) reading.getScene().lookup("#ai-status")).getText());
            return null;
        });

        String material = "**我们采用分层采样。**\n\n局限是样本较少。";
        String extraction = """
                {"fields":{
                  "authors":{"value":["无依据的作者"],"evidence":"我们采用分层采样。","verified":true},
                  "method":{"value":"分层采样","evidence":"我们采用分层采样。","verified":true},
                  "limitations":{"value":["样本较少"],"evidence":"局限是样本较少。"}
                }}
                """;
        AIPanel stale = onFx(() -> {
            app.openFile(paper.path());
            var panel = openAIPanel(stage, 1);
            assertEquals("Markdown 原文", materialTabs(panel).getSelectionModel().getSelectedItem().getText());
            rawMaterial(panel).setText("a".repeat(12001));
            button(panel, "#ai-send").fire();
            assertTrue(((Label) panel.getScene().lookup("#ai-status")).getText().contains("超过"));
            assertTrue(requests.isEmpty());
            rawMaterial(panel).setText(material);
            materialTabs(panel).getSelectionModel().select(0);
            button(panel, "#ai-help").fire();
            var help = visibleHelp();
            assertEquals(HelpWindow.Topic.PAPER, activeHelpTopic(help));
            help.close();
            assertTrue(requests.isEmpty());
            return panel;
        });
        await(() -> onFx(() -> renderedText(stale, "#ai-material-preview", "strong").equals("我们采用分层采样。")));
        onFx(() -> {
            materialTabs(stale).getSelectionModel().select(1);
            assertEquals(material, rawMaterial(stale).getText());
            ((CheckBox) stale.getScene().lookup("#ai-field-authors")).setSelected(true);
            materialTabs(stale).getSelectionModel().select(0);
            button(stale, "#ai-send").fire();
            editor(stage).appendText("临时编辑");
            editor(stage).setText(paperBody);
            return null;
        });
        var paperRequest = takeRequest(requests);
        assertTrue(paperRequest.prompt().contains(material));
        paperRequest.answer().complete(extraction);
        await(() -> onFx(() -> stale.getScene().lookup("#ai-take-method") != null));
        onFx(() -> {
            assertTrue(button(stale, "#ai-adopt").isDisabled());
            assertTrue(((Label) stale.getScene().lookup("#ai-status")).getText().contains("已变化"));
            return null;
        });

        AIPanel switched = onFx(() -> {
            var panel = openAIPanel(stage, 1);
            prepareExtraction(panel, material);
            app.openFile(note.path());
            app.openFile(paper.path());
            return panel;
        });
        takeRequest(requests).answer().complete(extraction);
        await(() -> onFx(() -> switched.getScene().lookup("#ai-take-method") != null));
        onFx(() -> {
            ((CheckBox) switched.getScene().lookup("#ai-take-method")).setSelected(true);
            assertTrue(button(switched, "#ai-adopt").isDisabled());
            return null;
        });
        assertTrue(repository.paperSources(repository.read(paper.path())).isEmpty());

        AIPanel attempt = onFx(() -> {
            var panel = openAIPanel(stage, 1);
            prepareExtraction(panel, material);
            return panel;
        });
        takeRequest(requests).answer().complete(extraction);
        await(() -> onFx(() -> attempt.getScene().lookup("#ai-take-method") != null));
        String outside = Files.readString(paper.path()).replace("个人阅读笔记", "外部更改先保留");
        Files.writeString(paper.path(), outside);
        onFx(() -> {
            assertTrue(((CheckBox) attempt.getScene().lookup("#ai-take-authors")).isDisabled());
            ((CheckBox) attempt.getScene().lookup("#ai-take-method")).setSelected(true);
            button(attempt, "#ai-adopt").fire();
            assertTrue(((Label) attempt.getScene().lookup("#ai-status")).getText().contains("保存失败"));
            assertFalse(button(attempt, "#ai-adopt").isDisabled());
            assertEquals(paperBody, editor(stage).getText());
            return null;
        });
        assertEquals(outside, Files.readString(paper.path()));
        assertTrue(repository.paperSources(repository.read(paper.path())).isEmpty());

        AIPanel accept = onFx(() -> {
            app.openFile(paper.path());
            var panel = openAIPanel(stage, 1);
            prepareExtraction(panel, material);
            return panel;
        });
        takeRequest(requests).answer().complete(extraction);
        await(() -> onFx(() -> accept.getScene().lookup("#ai-take-method") != null));
        onFx(() -> {
            ((CheckBox) accept.getScene().lookup("#ai-take-method")).setSelected(true);
            button(accept, "#ai-adopt").fire();
            assertTrue(((Label) accept.getScene().lookup("#ai-status")).getText().contains("已保存"));
            assertTrue(button(accept, "#ai-adopt").isDisabled());
            accept.close();
            stage.close();
            return null;
        });
        var saved = repository.read(paper.path());
        assertEquals(paper.id(), saved.id());
        assertEquals("分层采样", saved.paper().method());
        assertEquals(List.of("人工作者"), saved.paper().authors());
        assertTrue(saved.paper().limitations().isEmpty());
        assertTrue(saved.body().contains("外部更改先保留"));
        assertFalse(saved.body().contains(material));
        assertEquals(List.of(new PaperSource(PaperField.METHOD, "ai_mock", "我们采用分层采样。", false)),
                repository.paperSources(saved));

        var reopened = new LinkNoteApp(ignored -> null, true, testWordFile());
        Stage restart = onFx(() -> launch(reopened));
        onFx(() -> {
            reopened.openFile(note.path());
            search(restart).setText("采样论文");
            searchResults(restart).getSelectionModel().selectFirst();
            assertEquals("采样论文", title(restart).getText());
            restart.getScene().getRoot().applyCss();
            assertEquals("分层采样", textArea(restart, "#paper-method").getText());
            assertEquals("引用此笔记 · 1", ((TitledPane) restart.getScene().lookup("#backlinks")).getText());
            var verify = answerDialog("标记已核验", dialog -> {
                var sources = (ListView<?>) dialog.lookup("#paper-sources-list");
                assertFalse(((PaperSource) sources.getItems().getFirst()).verified());
                sources.getSelectionModel().selectFirst();
            });
            ((MenuButton) restart.getScene().lookup("#ai-menu")).getItems().get(2).fire();
            verify.join();
            button(restart, "#graph-button").fire();
            assertGraphSummary(restart, 2);
            restart.close();
            return null;
        });
        assertTrue(repository.paperSources(repository.read(paper.path())).getFirst().verified());
    }

    private static void prepareExtraction(AIPanel panel, String material) {
        rawMaterial(panel).setText(material);
        ((CheckBox) panel.getScene().lookup("#ai-field-authors")).setSelected(true);
        button(panel, "#ai-send").fire();
    }

    private static TabPane materialTabs(AIPanel panel) {
        return (TabPane) panel.getScene().lookup("#ai-material-tabs");
    }

    private static TextArea rawMaterial(AIPanel panel) {
        return (TextArea) materialTabs(panel).getTabs().get(1).getContent();
    }

    private static HelpWindow visibleHelp() {
        return Window.getWindows().stream().filter(HelpWindow.class::isInstance).map(HelpWindow.class::cast)
                .filter(HelpWindow::isShowing).findFirst().orElseThrow();
    }

    private static Object activeHelpTopic(HelpWindow help) {
        return ((ListView<?>) help.getScene().lookup("#help-topics")).getSelectionModel().getSelectedItem();
    }

    private static void verifyWelcomeHelp(Stage main) throws Exception {
        HelpWindow help = onFx(() -> {
            button(main, "#help-button").fire();
            var window = visibleHelp();
            assertEquals(HelpWindow.Topic.QUICK_START, activeHelpTopic(window));
            assertNotNull(main.getScene().lookup("#welcome"));
            return window;
        });
        for (var topic : HelpWindow.Topic.values()) {
            onFx(() -> {
                var topics = (ListView<?>) help.getScene().lookup("#help-topics");
                topics.getSelectionModel().select(topic.ordinal());
                return null;
            });
            await(() -> onFx(() -> renderedText(help, "#help-content", "h1").equals(topic.toString())
                    && !renderedText(help, "#help-content", "li").isBlank()));
        }
        onFx(() -> {
            help.close();
            assertNotNull(main.getScene().lookup("#welcome"));
            return null;
        });
    }

    private static String renderedText(Stage stage, String id, String selector) {
        if (!(stage.getScene().lookup(id) instanceof WebView web)) {
            return "";
        }
        var document = web.getEngine().getDocument();
        if (document == null) {
            return "";
        }
        return String.valueOf(web.getEngine().executeScript(
                "document.querySelector('" + selector + "')?.textContent || ''"));
    }

    private static AIRequest takeRequest(LinkedBlockingQueue<AIRequest> requests) throws InterruptedException {
        var request = requests.poll(5, TimeUnit.SECONDS);
        assertNotNull(request, "应该从 AI 面板提交一次请求");
        return request;
    }

    private static final String FORMULA_REPLY = "{\"status\":\"ok\",\"formula\":\"\\\\frac{a^2}{b}\"}";

    private void verifyWriting() throws Exception {
        var repo = new MarkdownNoteRepository(Files.createDirectory(vault.resolve("整理测试")));
        var note = repo.create("测试笔记");
        var destination = repo.create("相关笔记");
        String part = "公式 $a=b$ 与 [[相关笔记]]";
        String body = "仅在本机\n\n" + part + "\n\n结束";
        repo.save(note, note.title(), body);
        var requests = new LinkedBlockingQueue<AIRequest>();
        var app = controlledAI(requests);
        var stage = onFx(() -> launch(app));
        var panel = onFx(() -> {
            app.openFile(note.path());
            stage.getScene().getRoot().applyCss();
            stage.getScene().getRoot().layout();
            editor(stage).selectRange(body.indexOf(part), body.indexOf(part) + part.length());
            var window = openAIPanel(stage, 4);
            button(window, "#ai-send").fire();
            return window;
        });
        var request = takeRequest(requests);
        assertTrue(request.prompt().contains(part));
        assertFalse(request.prompt().contains("仅在本机"));
        request.answer().complete("## 推导\n\n" + part);
        await(() -> onFx(() -> renderedText(panel, "#writing-preview", "h2").equals("推导")));
        onFx(() -> {
            button(panel, "#ai-adopt").fire();
            assertTrue(aiStatus(panel).contains("已保存"), aiStatus(panel));
            assertTrue(button(panel, "#ai-adopt").isDisabled());
            assertEquals(body.replace(part, "## 推导\n\n" + part), editor(stage).getText());
            panel.close();
            app.openFile(destination.path());
            fireBacklink(stage, "测试笔记");
            return null;
        });
        String saved = repo.read(note.path()).body();
        assertEquals(body.replace(part, "## 推导\n\n" + part), saved);
        var summaryPanel = onFx(() -> {
            editor(stage).positionCaret(0);
            var window = openAIPanel(stage, 0);
            button(window, "#ai-test-connection").fire();
            return window;
        });
        var probe = takeRequest(requests);
        assertEquals("LinkNote connection test. Reply OK.", probe.prompt());
        probe.answer().complete("OK");
        await(() -> onFx(() -> aiStatus(summaryPanel).contains("模拟连接成功")));
        onFx(() -> {
            var settings = (javafx.scene.control.TitledPane) summaryPanel.getScene().lookup(".titled-pane");
            var scenario = (ComboBox<?>) settings.getContent().lookup("#ai-scenario");
            scenario.getSelectionModel().select(1);
            button(summaryPanel, "#ai-send").fire();
            return null;
        });
        await(() -> onFx(() -> aiStatus(summaryPanel).contains("超时")));
        assertTrue(requests.isEmpty());
        onFx(() -> {
            var settings = (javafx.scene.control.TitledPane) summaryPanel.getScene().lookup(".titled-pane");
            ((ComboBox<?>) settings.getContent().lookup("#ai-scenario")).getSelectionModel().select(0);
            button(summaryPanel, "#ai-send").fire();
            return null;
        });
        takeRequest(requests).answer().complete("精简总结");
        await(() -> onFx(() -> summaryPanel.getScene().lookup("#ai-adopt") != null));
        onFx(() -> {
            var append = button(summaryPanel, "#ai-adopt");
            append.fire();
            append.fire();
            assertTrue(aiStatus(summaryPanel).contains("已追加"), aiStatus(summaryPanel));
            summaryPanel.close();
            return null;
        });
        String appended = repo.read(note.path()).body();
        assertEquals(saved + "\n\n## AI 阅读总结（Mock，待核验）\n\n精简总结\n", appended);
        for (String scenario : List.of("markup", "revision", "selection", "disk")) {
            var view = onFx(() -> {
                editor(stage).selectRange(0, scenario.equals("selection") ? 3 : 0);
                var window = openAIPanel(stage, 4);
                button(window, "#ai-send").fire();
                return window;
            });
            takeRequest(requests).answer().complete(scenario.equals("markup") ? "丢失公式" : "整理\n\n" + saved);
            await(() -> onFx(() -> view.getScene().lookup("#ai-adopt") != null));
            onFx(() -> {
                var area = editor(stage);
                if (scenario.equals("revision")) {
                    area.appendText("x");
                    area.deletePreviousChar();
                }
                if (scenario.equals("selection")) area.selectRange(2, 5);
                if (scenario.equals("disk")) Files.writeString(note.path(), "\n外部编辑", java.nio.file.StandardOpenOption.APPEND);
                var save = button(view, "#ai-adopt");
                if (scenario.equals("revision") || scenario.equals("selection")) assertTrue(save.isDisabled());
                save.fire();
                if (!save.isDisabled()) assertTrue(aiStatus(view).contains("已保留"), aiStatus(view));
                assertEquals(appended, area.getText());
                view.close();
                return null;
            });
            assertEquals(appended + (scenario.equals("disk") ? "\n外部编辑" : ""), repo.read(note.path()).body());
        }
        onFx(() -> { stage.close(); return null; });
    }

    private void verifyFormulaCompletion() throws Exception {
        Path directory = Files.createDirectory(vault.resolve("公式补全"));
        var repository = new MarkdownNoteRepository(directory);
        var note = repository.create("分式");
        var other = repository.create("另一页");
        String body = "SYNTHETIC_NEVER_SEND\n\n分式 $\\frac{a}{b}$ 及后续正文。\n";
        repository.save(note, note.title(), body);
        var requests = new LinkedBlockingQueue<AIRequest>();
        var app = controlledAI(requests);
        Stage stage = onFx(() -> {
            var window = launch(app);
            app.openFile(note.path());
            window.getScene().getRoot().applyCss();
            window.getScene().getRoot().layout();
            return window;
        });
        int caret = body.indexOf("{a") + 2;
        onFx(() -> {
            editor(stage).positionCaret(0);
            var dismissed = answerDialog("确定", dialog -> assertEquals("请将光标放进公式", dialog.getHeaderText()));
            ((MenuButton) stage.getScene().lookup("#ai-menu")).getItems().get(3).fire();
            dismissed.join();
            return null;
        });
        var panel = onFx(() -> {
            editor(stage).positionCaret(caret);
            var dialog = openAIPanel(stage, 3);
            assertEquals("\\frac{a}{b}", textArea(dialog, "#ai-original").getText());
            assertTrue(textArea(dialog, "#ai-material").getText().isEmpty());
            button(dialog, "#ai-help").fire();
            var help = visibleHelp();
            assertEquals(HelpWindow.Topic.FORMULA, activeHelpTopic(help));
            help.close();
            assertTrue(requests.isEmpty());
            textArea(dialog, "#ai-material").setText("分子为 a 的平方");
            button(dialog, "#ai-send").fire();
            return dialog;
        });
        var request = takeRequest(requests);
        assertTrue(request.prompt().contains("分子为 a 的平方"));
        assertFalse(request.prompt().contains("SYNTHETIC_NEVER_SEND"));
        request.answer().complete(FORMULA_REPLY);
        await(() -> onFx(() -> {
            var adopt = button(panel, "#ai-adopt");
            return adopt != null && !adopt.isDisabled();
        }));
        String after = body.substring(0, caret) + "^2" + body.substring(caret);
        onFx(() -> {
            assertEquals("\\frac{a^2}{b}", textArea(panel, "#ai-formula-source").getText());
            assertEquals("\\frac{a^2}{b}", renderedText(panel, "#ai-formula-preview", ".katex annotation"));
            button(panel, "#ai-adopt").fire();
            assertEquals(after, editor(stage).getText());
            assertTrue(((Label) stage.getScene().lookup("#save-status")).getText().contains("已替换公式"));
            return null;
        });
        assertEquals(body, repository.read(note.path()).body());
        onFx(() -> {
            button(stage, "#save-button").fire();
            assertTrue(((Label) stage.getScene().lookup("#save-status")).getText().startsWith("已保存"));
            return null;
        });
        assertEquals(after, repository.read(note.path()).body());

        for (int change = 0; change < 3; change++) {
            var stale = requestFormula(stage, caret);
            var late = takeRequest(requests);
            int action = change;
            onFx(() -> {
                if (action == 0) {
                    editor(stage).appendText("临时修改");
                    editor(stage).setText(after);
                } else if (action == 1) {
                    editor(stage).positionCaret(caret + 1);
                    editor(stage).positionCaret(caret);
                } else {
                    app.openFile(other.path());
                    app.openFile(note.path());
                }
                assertTrue(aiStatus(stale).contains("目标已变化"));
                return null;
            });
            assertTrue(late.answer().complete(FORMULA_REPLY));
            onFx(() -> {
                assertTrue(button(stale, "#ai-adopt") == null || button(stale, "#ai-adopt").isDisabled());
                assertEquals(after, editor(stage).getText());
                stale.close();
                return null;
            });
        }

        var invalid = requestFormula(stage, caret);
        takeRequest(requests).answer().complete("{\"status\":\"ok\",\"formula\":\"{\"}");
        await(() -> onFx(() -> aiStatus(invalid).contains("无法渲染")));
        onFx(() -> {
            assertTrue(button(invalid, "#ai-adopt").isDisabled());
            invalid.close();
            return null;
        });
        var cancelled = requestFormula(stage, caret);
        var pending = takeRequest(requests);
        onFx(() -> {
            button(cancelled, "#ai-cancel").fire();
            return null;
        });
        assertTrue(pending.answer().complete(FORMULA_REPLY));
        onFx(() -> {
            assertTrue(aiStatus(cancelled).contains("已取消"));
            cancelled.close();
            return null;
        });
        var timedOut = requestFormula(stage, caret);
        takeRequest(requests).answer().completeExceptionally(new HttpTimeoutException("mock timeout"));
        await(() -> onFx(() -> aiStatus(timedOut).contains("超时")));
        onFx(() -> {
            assertTrue(aiStatus(timedOut).startsWith("Mock"));
            assertEquals(after, editor(stage).getText());
            assertTrue(button(stage, "#save-button").isDisabled());
            stage.close();
            return null;
        });
        assertEquals(after, repository.read(note.path()).body());
    }

    private static AIPanel requestFormula(Stage stage, int caret) throws Exception {
        return onFx(() -> {
            editor(stage).positionCaret(caret);
            var panel = openAIPanel(stage, 3);
            button(panel, "#ai-send").fire();
            return panel;
        });
    }

    private void verifyWholeFormula() throws Exception {
        var dir = Files.createDirectory(vault.resolve("整式替换"));
        var repo = new MarkdownNoteRepository(dir);
        var note = repo.create("截图复现");
        var app = new LinkNoteApp(MockAIClient::new, true, testWordFile());
        Stage stage = onFx(() -> {
            var window = launch(app);
            app.openFile(note.path());
            return window;
        });
        String prefix = "~~~c\n#include<stdio.h>\n~~~\n\n";
        for (String raw : List.of("$ S = 1/2 ab $", "$ S = 1/2 ab", "S = 1/2 ab", "$$ S = 1/2 ab $$")) {
            var dialog = onFx(() -> {
                var edit = editor(stage);
                edit.setText(prefix + raw + "\n\n[[目标]]");
                if (raw.startsWith("$")) edit.positionCaret(prefix.length() + raw.length());
                else edit.selectRange(prefix.length(), prefix.length() + raw.length());
                var window = openAIPanel(stage, 3);
                button(window, "#ai-send").fire();
                return window;
            });
            await(() -> onFx(() -> button(dialog, "#ai-adopt") != null && !button(dialog, "#ai-adopt").isDisabled()));
            onFx(() -> {
                String d = raw.startsWith("$$") ? "$$" : "$";
                button(dialog, "#ai-adopt").fire();
                assertEquals(prefix + d + "S=\\frac{1}{2}ab" + d + "\n\n[[目标]]", editor(stage).getText());
                editor(stage).undo();
                assertEquals(prefix + raw + "\n\n[[目标]]", editor(stage).getText());
                editor(stage).redo();
                button(stage, "#save-button").fire();
                return null;
            });
            assertTrue(repo.read(note.path()).body().contains("S=\\frac{1}{2}ab"));
        }
        onFx(() -> { stage.close(); return null; });
    }

    private void verifyRepeatedFormulaAndConflict() throws Exception {
        var folder = Files.createDirectory(vault.resolve("repeated"));
        var repo = new MarkdownNoteRepository(folder);
        var note = repo.create("连续写作");
        var queue = new LinkedBlockingQueue<AIRequest>();
        var app = controlledAI(queue, testWordFile());
        Stage stage = onFx(() -> {
            var window = launch(app);
            app.openFile(note.path());
            return window;
        });
        var json = new com.fasterxml.jackson.databind.json.JsonMapper();
        for (int i=0; i<=10; i++) {
            String condition = "已知三角形夹角 C，变量 a、b。";
            String raw = "## 面积\n\n" + condition + "\n$u$，$ S_" + i + " = $，$v$。\n\n## 其他\nNO_SEND";
            String latex = "S_" + i + "=\\frac{ab\\sin C}{2}";
            boolean useContext = i%2==1;
            var panel = onFx(() -> {
                editor(stage).setText(raw);
                editor(stage).positionCaret(raw.indexOf(" = "));
                var dialog = openAIPanel(stage,3);
                var nearby = (CheckBox) dialog.getScene().lookup("#ai-nearby");
                assertNotNull(nearby);
                assertFalse(nearby.isSelected());
                if (useContext) nearby.fire();
                button(dialog,"#ai-send").fire();
                button(dialog,"#ai-send").fire();
                return dialog;
            });
            var request = takeRequest(queue);
            assertTrue(queue.isEmpty());
            var input = json.readTree(request.prompt().substring(request.prompt().lastIndexOf("\n\n") < 0 ? 0 : request.prompt().lastIndexOf("\n\n")+2));
            assertEquals(useContext, input.path("context").asText().contains(condition));
            assertFalse(request.prompt().contains("NO_SEND"));
            request.answer().complete(json.writeValueAsString(java.util.Map.of("status","ok","formula",latex)));
            await(() -> onFx(() -> button(panel,"#ai-adopt")!=null && !button(panel,"#ai-adopt").isDisabled()));
            boolean conflict = i==10;
            if (conflict) Files.writeString(note.path(), "\nEXTERNAL", java.nio.file.StandardOpenOption.APPEND);
            String expected = raw.replace("$ S_" + i + " = $", "$"+latex+"$");
            onFx(() -> {
                button(panel,"#ai-adopt").fire();
                if (conflict) {
                    assertTrue(aiStatus(panel).contains("磁盘"));
                    assertEquals(raw,editor(stage).getText());
                    panel.close();
                } else {
                    assertEquals(expected,editor(stage).getText());
                    button(stage,"#save-button").fire();
                }
                return null;
            });
            if (conflict) assertTrue(Files.readString(note.path()).endsWith("EXTERNAL"));
            else assertEquals(expected,repo.read(note.path()).body());
        }
        onFx(() -> { stage.hide(); return null; });
    }

    private void verifyLiveRevision() throws Exception {
        var folder = Files.createDirectory(vault.resolve("合成验收"));
        var repo = new MarkdownNoteRepository(folder);
        var note = repo.create("力学");
        var paper = repo.createPaper("虚构样本");
        var profile = Files.createDirectory(folder.resolve("settings")).resolve("completion_words.json");
        var app = new LinkNoteApp(MockAIClient::new, false, profile);
        Stage stage = onFx(() -> {
            var window = launch(app);
            app.openFile(note.path());
            window.getScene().getRoot().applyCss();
            window.getScene().getRoot().layout();
            editor(window).requestFocus();
            return window;
        });
        var area = onFx(() -> editor(stage));
        liveFormula(stage, "## 动能\n物体质量为 m，速度为 v。\n$E_k =│", "动能公式，请用 E_k=\\frac{1}{2}mv^2", "E_k=\\frac{1}{2}mv^2");
        for (int action : List.of(4, 0, 1)) {
            var panel = onFx(() -> {
                if (action == 4) {
                    area.appendText("\n\n固定质量，速度加倍，动能变成原来的四倍。参考 [[力学]]。");
                    area.positionCaret(0);
                }
                if (action == 1) app.openFile(paper.path());
                var dialog = openAIPanel(stage, action);
                assertTrue(dialog.getScene().lookup("#ai-test-connection") == null);
                if (action == 1) {
                    for (String field : List.of("research_question", "contributions")) {
                        ((CheckBox) dialog.getScene().lookup("#ai-field-" + field)).setSelected(false);
                    }
                    rawMaterial(dialog).setText("本研究采用分层采样。研究局限是样本量小。");
                }
                button(dialog, "#ai-send").fire();
                return dialog;
            });
            waitForLive(() -> !aiStatus(panel).contains("等待模型"));
            onFx(() -> {
                var save = button(panel, "#ai-adopt");
                assertNotNull(save, aiStatus(panel));
                if (action == 1) {
                    var method = (CheckBox) panel.getScene().lookup("#ai-take-method");
                    assertFalse(method.isDisabled(), "合成摘要中的方法没有通过证据校验");
                    method.fire();
                    var limitations = (CheckBox) panel.getScene().lookup("#ai-take-limitations");
                    assertFalse(limitations.isDisabled(), "局限缺乏原文依据");
                    limitations.fire();
                }
                assertFalse(save.isDisabled(), aiStatus(panel));
                save.fire();
                assertTrue(aiStatus(panel).contains("已保存") || aiStatus(panel).contains("已追加并保存"), aiStatus(panel));
                panel.close();
                return null;
            });
            String body = repo.read(note.path()).body();
            assertTrue(body.contains("[[力学]]") && body.contains("四倍"));
            if (action == 0) assertTrue(body.contains("AI 阅读总结"));
            if (action == 1) {
                String method = repo.read(paper.path()).paper().method();
                assertNotNull(method);
                assertTrue(method.contains("分层"));
                assertFalse(repo.read(paper.path()).paper().limitations().isEmpty());
                assertEquals(2, repo.paperSources(repo.read(paper.path())).size());
                assertFalse(repo.paperSources(repo.read(paper.path())).getFirst().verified());
            }
            System.out.println("Live validation passed, menu " + action);
        }
        onFx(() -> { stage.close(); return null; });
    }

    private static void waitForLive(Callable<Boolean> condition) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(35);
        while (System.nanoTime() < deadline && !onFx(condition)) Thread.sleep(80);
    }

    private void verifyLiveFormulaCompletion() throws Exception {
        Path directory = Files.createDirectory(vault.resolve("合成公式材料"));
        var repository = new MarkdownNoteRepository(directory);
        var note = repository.create("公式接口实测");
        var app = testApp();
        Stage stage = onFx(() -> {
            var window = launch(app);
            app.openFile(note.path());
            window.getScene().getRoot().applyCss();
            window.getScene().getRoot().layout();
            return window;
        });
        String inline = "行内 $\\frac{a│}{b}$，分子为 a 的平方。";
        String display = "\n\n$$\nx^2+y^2=│\n$$\n";
        liveFormula(stage, "$\\int_1^e \\frac{1}{x}\\,dx=│$", "定积分", "\\int_1^e\\frac{1}{x}\\,dx=1");
        liveFormula(stage, inline, "分子用 a 的平方，分母 b 保持不变。", "\\frac{a^2}{b}");
        String firstSaved = repository.read(note.path()).body();
        liveFormula(stage, firstSaved + display, "勾股定理，斜边用 z 表示。", "x^2+y^2=z^2");
        String saved = repository.read(note.path()).body();
        onFx(() -> {
            stage.close();
            return null;
        });
        var receiver = testApp();
        Stage reopened = onFx(() -> {
            var window = launch(receiver);
            receiver.openFile(note.path());
            return window;
        });
        await(() -> onFx(() -> renderedText(reopened, "#note-preview", ".math-inline .katex annotation").contains("\\frac")
                && renderedText(reopened, "#note-preview", ".math-display .katex annotation").contains("z")));
        onFx(() -> {
            assertEquals(saved, editor(reopened).getText());
            reopened.close();
            return null;
        });
    }

    private static void liveFormula(Stage stage, String marked, String context, String expected) throws Exception {
        var panel = onFx(() -> {
            placeCaret(editor(stage), marked);
            var dialog = openAIPanel(stage, 3);
            assertTrue(dialog.getScene().lookup("#ai-test-connection") == null);
            textArea(dialog, "#ai-material").setText(context);
            button(dialog, "#ai-send").fire();
            return dialog;
        });
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(36);
        while (System.nanoTime() < deadline && onFx(() ->
                aiStatus(panel).contains("等待模型") || aiStatus(panel).contains("正在验证"))) {
            Thread.sleep(80);
        }
        onFx(() -> {
            assertNotNull(button(panel, "#ai-adopt"), aiStatus(panel));
            assertFalse(button(panel, "#ai-adopt").isDisabled(), aiStatus(panel));
            String combined = textArea(panel, "#ai-formula-source").getText().replaceAll("\\s+", "")
                    .replace("^{2}", "^2");
            if (expected.startsWith("\\int")) assertTrue(combined.endsWith("=1"), combined);
            else assertEquals(expected, combined);
            button(panel, "#ai-adopt").fire();
            button(stage, "#save-button").fire();
            return null;
        });
    }

    private static String aiStatus(AIPanel panel) {
        return ((Label) panel.getScene().lookup("#ai-status")).getText();
    }

    private static AIPanel openAIPanel(Stage owner, int item) {
        ((MenuButton) owner.getScene().lookup("#ai-menu")).getItems().get(item).fire();
        return Window.getWindows().stream().filter(AIPanel.class::isInstance).map(AIPanel.class::cast)
                .filter(panel -> panel.getOwner() == owner && panel.isShowing()).findFirst().orElseThrow();
    }

    private static TextArea textArea(Stage stage, String selector) {
        return (TextArea) stage.getScene().lookup(selector);
    }

    private void verifyPaperAndPortableImage() throws Exception {
        Path source = Files.createDirectory(vault.resolve("论文笔记"));
        Path assets = Files.createDirectory(source.resolve("assets"));
        Path picture = assets.resolve("实验 图.png");
        assertTrue(ImageIO.write(new BufferedImage(5, 3, BufferedImage.TYPE_INT_RGB), "png", picture.toFile()));
        var repository = new MarkdownNoteRepository(source);
        Path readingList = repository.create("阅读清单").path();
        var app = testApp();
        Stage stage = onFx(() -> launch(app));
        onFx(() -> {
            app.openFile(readingList);
            var name = answerDialog("确定", dialog ->
                    ((TextField) dialog.lookup(".text-field")).setText("图像处理论文"));
            button(stage, "#new-paper-button").fire();
            name.join();
            assertEquals("图像处理论文", title(stage).getText());
            assertTrue(editor(stage).getText().contains("## 阅读材料"));
            assertTrue(editor(stage).getText().contains("## 关联笔记"));
            stage.getScene().getRoot().applyCss();
            var year = (TextField) stage.getScene().lookup("#paper-year");
            assertEquals("未知", year.getPromptText());
            year.setText("无效年份");
            assertFalse(button(stage, "#save-button").isDisabled());
            var invalid = answerDialog("确定", dialog -> assertEquals("保存失败", dialog.getHeaderText()));
            button(stage, "#save-button").fire();
            invalid.join();
            assertEquals("无效年份", year.getText());
            assertTrue(((Label) stage.getScene().lookup("#save-status")).getText().contains("保存失败"));
            year.setText("2026");
            ((TextArea) stage.getScene().lookup("#paper-authors")).setText("甲\n乙");
            ((TextArea) stage.getScene().lookup("#paper-method")).setText("局部采样");
            editor(stage).appendText("\n个人笔记：对照实验。\n\n![实验图](assets/实验%20图.png)\n\n$x^2$\n");
            button(stage, "#save-button").fire();
            assertTrue(button(stage, "#save-button").isDisabled());
            return null;
        });
        await(() -> onFx(() -> imageAndMathReady(stage)));
        var saved = repository.read(source.resolve("图像处理论文.md"));
        assertEquals(List.of("甲", "乙"), saved.paper().authors());
        assertEquals(2026, saved.paper().year());
        assertEquals("局部采样", saved.paper().method());
        assertNull(saved.paper().doi());

        onFx(() -> {
            app.openFile(readingList);
            editor(stage).setText("阅读入口 [[图像处理论文]]");
            button(stage, "#save-button").fire();
            stage.close();
            return null;
        });
        Path received = Files.move(source, vault.resolve("接收 目录"));
        var reopened = testApp();
        Stage restarted = onFx(() -> launch(reopened));
        onFx(() -> {
            reopened.openFile(received.resolve(readingList.getFileName()));
            search(restarted).setText("图像处理 个人笔记");
            assertEquals(List.of("图像处理论文"), resultTitles(searchResults(restarted)));
            searchResults(restarted).getSelectionModel().selectFirst();
            restarted.getScene().getRoot().applyCss();
            assertEquals("2026", ((TextField) restarted.getScene().lookup("#paper-year")).getText());
            assertEquals("局部采样", ((TextArea) restarted.getScene().lookup("#paper-method")).getText());
            assertEquals("引用此笔记 · 1", ((TitledPane) restarted.getScene().lookup("#backlinks")).getText());
            return null;
        });
        await(() -> onFx(() -> imageAndMathReady(restarted)));
        onFx(() -> {
            var rename = answerDialog("查看影响", dialog -> {
                ((TextField) dialog.lookup("#rename-title")).setText("图像论文");
                ((TextField) dialog.lookup("#rename-filename")).setText("image-paper");
            });
            var confirmation = answerDialog("重命名", dialog -> assertEquals("确认重命名", dialog.getHeaderText()));
            button(restarted, "#rename-button").fire();
            rename.join();
            confirmation.join();
            button(restarted, "#graph-button").fire();
            button(restarted, "#graph-relayout").fire();
            button(restarted, "#graph-relayout").fire();
            return null;
        });
        await(() -> onFx(() -> "布局完成".equals(((Label) restarted.getScene().lookup("#graph-layout-status")).getText())));
        onFx(() -> {
            var root = restarted.getScene().getRoot();
            root.applyCss();
            root.layout();
            var paper = graphNode(restarted, "图像论文");
            assertTrue(paper.getStyleClass().contains("graph-paper-node"));
            double originalWidth = paper.localToScene(paper.getBoundsInLocal()).getWidth();
            button(restarted, "#graph-zoom-in").fire();
            assertTrue(paper.localToScene(paper.getBoundsInLocal()).getWidth() > originalWidth);
            var position = paper.localToScene(10, 10);
            double x = paper.getLayoutX();
            paper.fireEvent(new MouseEvent(MouseEvent.MOUSE_DRAGGED, position.getX() - 55, position.getY() + 5,
                    0, 0, MouseButton.PRIMARY, 1, false, false, false, false,
                    true, false, false, false, false, false, null));
            root.layout();
            assertNotEquals(x, paper.getLayoutX());
            graphNode(restarted, "阅读清单").fire();
            assertTrue(editor(restarted).getText().contains("[[./image-paper]]"));
            return null;
        });
        await(() -> onFx(() -> previewLink(restarted, "./image-paper") != null));
        onFx(() -> {
            clickPreview(restarted, "./image-paper");
            return null;
        });
        await(() -> onFx(() -> title(restarted).getText().equals("图像论文")));
        var renamed = new MarkdownNoteRepository(received).read(received.resolve("image-paper.md"));
        assertEquals(saved.id(), renamed.id());
        assertEquals(saved.paper(), renamed.paper());
        assertFalse(Files.exists(source));
        onFx(() -> {
            fireBacklink(restarted, "阅读清单");
            assertEquals("阅读清单", title(restarted).getText());
            return null;
        });
        verifyGraphLimitAndSession(reopened, restarted, received.resolve(readingList.getFileName()));
    }

    private void verifyGraphLimitAndSession(LinkNoteApp app, Stage stage, Path readingList) throws Exception {
        Path crowded = Files.createDirectory(vault.resolve("crowded-graph"));
        Path sample = crowded.resolve("note-0.md");
        for (int i = 0; i <= 100; i++) {
            Files.writeString(crowded.resolve("note-" + i + ".md"), "Graph case " + i);
        }
        onFx(() -> {
            button(stage, "#graph-button").fire();
            button(stage, "#graph-relayout").fire();
            app.openFile(sample);
            button(stage, "#graph-button").fire();
            assertEquals("101 篇笔记", ((Label) stage.getScene().lookup("#graph-summary")).getText());
            assertTrue(button(stage, "#graph-relayout").isDisabled());
            assertTrue(stage.getScene().getRoot().lookupAll(".graph-node").isEmpty());
            button(stage, "#graph-button").fire();
            search(stage).setText("Graph case 100");
            assertEquals(List.of("note-100"), resultTitles(searchResults(stage)));
            return null;
        });
        Files.delete(crowded.resolve("note-100.md"));
        onFx(() -> {
            app.openFile(sample);
            button(stage, "#graph-button").fire();
            assertEquals("100 篇笔记 · 0 条关联", ((Label) stage.getScene().lookup("#graph-summary")).getText());
            assertFalse(button(stage, "#graph-relayout").isDisabled());
            app.openFile(readingList);
            button(stage, "#graph-button").fire();
            return null;
        });
        await(() -> onFx(() -> "布局完成".equals(((Label) stage.getScene().lookup("#graph-layout-status")).getText())));
        onFx(() -> {
            assertGraphSummary(stage, 1);
            graphNode(stage, "图像论文").fire();
            assertEquals("图像论文", title(stage).getText());
            stage.close();
            return null;
        });
    }

    private static boolean imageAndMathReady(Stage stage) {
        return Boolean.TRUE.equals(preview(stage).getEngine().executeScript("""
                document.querySelector('img[alt="实验图"]')?.naturalWidth === 5
                    && !!document.querySelector('.math-inline .katex')
                """));
    }

    private Path testWordFile() {
        return vault.resolve("settings/completion_words.json");
    }

    private LinkNoteApp testApp() {
        return new LinkNoteApp(MockAIClient::new, false, testWordFile());
    }

    private static Stage launch(LinkNoteApp app) {
        Stage stage = new Stage();
        app.start(stage);
        return stage;
    }

    private static Button button(Stage stage, String selector) {
        return (Button) stage.getScene().lookup(selector);
    }

    private void verifyLegacyRenameProtection(LinkNoteApp app, Stage stage) throws IOException {
        Path folder = Files.createDirectory(vault.resolve("external-vault"));
        String original = "---\ntitle: Legacy notes\nid: course-credit\ntype: reading-log\n---\n原始课程笔记\n";
        Path target = Files.writeString(folder.resolve("legacy.md"), original);
        String reference = "学习笔记引用 [[Legacy notes]]\n";
        Path source = Files.writeString(folder.resolve("source.md"), reference);

        app.openFile(source);
        search(stage).setText("Legacy notes");
        assertEquals(List.of("Legacy notes", "source"), resultTitles(searchResults(stage)));
        searchResults(stage).getSelectionModel().selectFirst();
        assertEquals("Legacy notes", title(stage).getText());

        var form = answerDialog("查看影响", dialog -> {
            ((TextField) dialog.lookup("#rename-title")).setText("Renamed");
            ((TextField) dialog.lookup("#rename-filename")).setText("renamed");
        });
        var warning = answerDialog("确定", dialog -> {
            assertEquals("无法生成重命名清单", dialog.getHeaderText());
            assertTrue(dialog.getContentText().contains("id"));
            assertTrue(dialog.getContentText().contains("type"));
        });
        button(stage, "#rename-button").fire();
        form.join();
        warning.join();
        assertEquals("Legacy notes", title(stage).getText());
        assertEquals(original, Files.readString(target));
        assertEquals(reference, Files.readString(source));
        assertFalse(Files.exists(folder.resolve("renamed.md")));

        search(stage).setText("Renamed");
        assertTrue(searchResults(stage).getItems().isEmpty());
        button(stage, "#graph-button").fire();
        assertGraphSummary(stage, 1);
        graphNode(stage, "Legacy notes").fire();
        fireBacklink(stage, "source");
        assertEquals("source", title(stage).getText());
    }

    private static void verifySearch(Stage stage) {
        TextField search = search(stage);
        var results = searchResults(stage);
        search.setText("缓存");
        assertEquals(List.of("缓存局部性", "矩阵分块"), resultTitles(results));
        assertEquals("矩阵分块", title(stage).getText());

        editor(stage).appendText("\n切换结果前的草稿");
        search.setText("时间局部性");
        assertEquals(List.of("缓存局部性"), resultTitles(results));
        var keepEditing = answerDialog("继续编辑", dialog -> {});
        results.getSelectionModel().selectFirst();
        keepEditing.join();
        assertEquals("矩阵分块", title(stage).getText());
        assertTrue(editor(stage).getText().contains("切换结果前的草稿"));
        assertNull(results.getSelectionModel().getSelectedItem());

        var discard = answerDialog("放弃修改", dialog -> {});
        results.getSelectionModel().selectFirst();
        discard.join();
        assertEquals("缓存局部性", title(stage).getText());
        button(stage, "#graph-button").fire();
        assertGraphSummary(stage, 1);
        graphNode(stage, "矩阵分块").fire();
        assertEquals("矩阵分块", title(stage).getText());

        String savedBody = editor(stage).getText();
        editor(stage).appendText("\n\n课堂验收唯一词");
        search.setText("课堂验收唯一词");
        assertTrue(results.getItems().isEmpty());
        button(stage, "#save-button").fire();
        assertEquals(List.of("矩阵分块"), resultTitles(results));
        assertTrue(((NoteSearch.Result) results.getItems().getFirst()).snippet().contains("课堂验收唯一词"));

        editor(stage).setText(savedBody);
        assertEquals(List.of("矩阵分块"), resultTitles(results));
        button(stage, "#save-button").fire();
        assertTrue(results.getItems().isEmpty());
        button(stage, "#clear-search").fire();
        assertTrue(search.getText().isEmpty());
        assertEquals(2, results.getItems().size());
    }

    private static TextField search(Stage stage) {
        return (TextField) stage.getScene().lookup("#note-search");
    }

    private static ListView<?> searchResults(Stage stage) {
        return (ListView<?>) stage.getScene().lookup("#notes-list");
    }

    private static List<String> resultTitles(ListView<?> results) {
        return results.getItems().stream().map(NoteSearch.Result.class::cast).map(result -> result.note().title()).toList();
    }

    private static void verifyGraph(Stage stage) {
        var toggle = button(stage, "#graph-button");
        toggle.fire();
        assertGraphSummary(stage, 1);
        graphNode(stage, "缓存局部性").fire();
        assertEquals("缓存局部性", title(stage).getText());
        fireBacklink(stage, "矩阵分块");

        String original = editor(stage).getText();
        editor(stage).setText(original.replace("详见 [[缓存局部性]]", "详见缓存局部性"));
        toggle.fire();
        assertGraphSummary(stage, 1);
        var keepEditing = answerDialog("继续编辑", dialog -> {});
        graphNode(stage, "缓存局部性").fire();
        keepEditing.join();
        assertGraphSummary(stage, 1);

        button(stage, "#save-button").fire();
        assertGraphSummary(stage, 0);
        var hint = (Label) stage.getScene().lookup("#graph-hint");
        assertTrue(hint.getText().contains("[[另一篇笔记的标题]]"));
        button(stage, "#graph-help").fire();
        var help = visibleHelp();
        assertEquals(HelpWindow.Topic.GRAPH, activeHelpTopic(help));
        help.close();
        graphNode(stage, "缓存局部性").fire();
        assertEquals("引用此笔记", ((TitledPane) stage.getScene().lookup("#backlinks")).getText());

        toggle.fire();
        graphNode(stage, "矩阵分块").fire();
        editor(stage).setText(original);
        toggle.fire();
        assertGraphSummary(stage, 0);
        button(stage, "#save-button").fire();
        assertGraphSummary(stage, 1);
        assertTrue(hint.getText().contains("双击节点打开笔记"));
        var target = graphNode(stage, "缓存局部性");
        target.fireEvent(new MouseEvent(MouseEvent.MOUSE_CLICKED, 0, 0, 0, 0, MouseButton.PRIMARY, 2,
                false, false, false, false, false, false, false, false, false, true, null));
        assertEquals("缓存局部性", title(stage).getText());
        fireBacklink(stage, "矩阵分块");
    }

    private static void assertGraphSummary(Stage stage, int edgeCount) {
        var scene = stage.getScene();
        scene.getRoot().applyCss();
        scene.getRoot().layout();
        assertEquals("2 篇笔记 · " + edgeCount + " 条关联", ((Label) scene.lookup("#graph-summary")).getText());
        assertEquals(2, scene.getRoot().lookupAll(".graph-node").size());
    }

    private static Button graphNode(Stage stage, String title) {
        return stage.getScene().getRoot().lookupAll(".graph-node").stream().map(Button.class::cast)
                .filter(node -> node.getText().equals(title)).findFirst().orElseThrow();
    }

    private static void fireBacklink(Stage stage, String title) {
        stage.getScene().getRoot().applyCss();
        var link = stage.getScene().getRoot().lookupAll(".backlink-button").stream()
                .map(Button.class::cast).filter(button -> button.getText().equals(title)).findFirst();
        link.orElseThrow().fire();
    }

    private static CompletableFuture<Void> answerDialog(String caption, java.util.function.Consumer<DialogPane> inspect) {
        var result = new CompletableFuture<Void>();
        // The queued callback runs inside the dialog's showAndWait event loop.
        Platform.runLater(() -> {
            var active = Window.getWindows().stream().filter(Window::isShowing).map(Window::getScene)
                    .filter(java.util.Objects::nonNull).map(scene -> scene.getRoot())
                    .filter(DialogPane.class::isInstance).map(DialogPane.class::cast).findFirst();
            if (active.isEmpty()) {
                result.completeExceptionally(new AssertionError("未打开对话框 " + caption));
                return;
            }
            DialogPane pane = active.get();
            try {
                inspect.accept(pane);
                var type = pane.getButtonTypes().stream()
                        .filter(candidate -> caption.equals(candidate.getText())).findFirst().orElse(ButtonType.OK);
                ((Button) pane.lookupButton(type)).fire();
                result.complete(null);
            } catch (Throwable failure) {
                pane.getScene().getWindow().hide();
                result.completeExceptionally(failure);
            }
        });
        return result;
    }

    private static void clickPreview(Stage stage, String target) {
        Element anchor = previewLink(stage, target);
        assertNotNull(anchor, "预览中需要有 " + target);
        var event = ((DocumentEvent) anchor.getOwnerDocument()).createEvent("Event");
        event.initEvent("click", true, true);
        ((EventTarget) anchor).dispatchEvent(event);
    }

    private static Element previewLink(Stage stage, String target) {
        var document = preview(stage).getEngine().getDocument();
        if (document != null) {
            var anchors = document.getElementsByTagName("a");
            for (int index = 0; index < anchors.getLength(); index++) {
                var element = (Element) anchors.item(index);
                if (target.equals(element.getAttribute("data-linknote-target"))) {
                    return element;
                }
            }
        }
        return null;
    }

    private static WebView preview(Stage stage) {
        return (WebView) stage.getScene().lookup("#note-preview");
    }

    private static TextField title(Stage stage) {
        return (TextField) stage.getScene().lookup("#note-title");
    }

    private static TextArea editor(Stage stage) {
        return (TextArea) stage.getScene().lookup("#note-editor");
    }

    private static void await(Callable<Boolean> condition) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            if (condition.call()) {
                return;
            }
            Thread.sleep(50);
        }
        fail("界面没有在限定时间内到达预期状态");
    }

    private static <T> T onFx(Callable<T> action) throws Exception {
        var result = new CompletableFuture<T>();
        Platform.runLater(() -> {
            try {
                result.complete(action.call());
            } catch (Throwable error) {
                result.completeExceptionally(error);
            }
        });
        return result.get(15, TimeUnit.SECONDS);
    }
}
