package linknote.ui;

import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeView;
import linknote.model.Note;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

public final class VaultTree extends TreeView<VaultTree.Entry> {
    public record Entry(Path path, Note note) {
        @Override
        public String toString() {
            if (note != null) {
                return note.title();
            }
            return path.getFileName() == null ? path.toString() : path.getFileName().toString();
        }
    }

    private final Map<Path, TreeItem<Entry>> items = new HashMap<>();
    private boolean updating;

    public VaultTree(Consumer<Entry> onSelect) {
        setId("vault-tree");
        setAccessibleText("笔记库目录树");
        getSelectionModel().selectedItemProperty().addListener((property, before, selected) -> {
            if (!updating && selected != null) {
                onSelect.accept(selected.getValue());
            }
        });
    }

    public void refresh(Path root, List<Path> folders, List<Note> notes, Path selected) {
        Set<Path> expanded = new HashSet<>();
        items.forEach((path, item) -> {
            if (item.isExpanded()) {
                expanded.add(path);
            }
        });
        items.clear();
        var rootItem = new TreeItem<>(new Entry(root, null));
        rootItem.setExpanded(true);
        items.put(root, rootItem);
        folders.stream().filter(path -> !path.equals(root)).forEach(path -> {
            var item = add(new Entry(path, null));
            item.setExpanded(expanded.contains(path));
        });
        notes.forEach(note -> add(new Entry(note.path(), note)));
        updating = true;
        setRoot(rootItem);
        updating = false;
        select(items.containsKey(selected) ? selected : root);
    }

    private TreeItem<Entry> add(Entry entry) {
        var item = new TreeItem<>(entry);
        items.put(entry.path(), item);
        items.get(entry.path().getParent()).getChildren().add(item);
        return item;
    }

    public void select(Path path) {
        var item = items.get(path);
        if (item == null) {
            return;
        }
        updating = true;
        for (var parent = item.getParent(); parent != null; parent = parent.getParent()) {
            parent.setExpanded(true);
        }
        getSelectionModel().select(item);
        updating = false;
    }
}
