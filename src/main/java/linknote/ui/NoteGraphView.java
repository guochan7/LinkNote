package linknote.ui;

import javafx.application.Platform;
import javafx.css.PseudoClass;
import javafx.geometry.Point2D;
import javafx.geometry.Pos;
import javafx.scene.Group;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Tooltip;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.transform.Scale;
import linknote.links.LinkIndex;
import linknote.model.Note;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;

public final class NoteGraphView extends BorderPane {
    private static final int MAX_NOTES = 100;
    private static final PseudoClass SELECTED = PseudoClass.getPseudoClass("selected");
    private final Label summary = new Label();
    private final Label layoutStatus = new Label();
    private final Label hint = new Label();
    private final GraphCanvas canvas = new GraphCanvas();
    private final Scale scale = new Scale(1, 1);
    private final ScrollPane scroll = new ScrollPane(new Group(canvas));
    private final Label notice = new Label();
    private final StackPane noticePane = new StackPane(notice);
    private final Consumer<Note> openNote;
    private final Button relayout;
    private final Button zoomIn;
    private final Button zoomOut;
    private final java.util.concurrent.ExecutorService worker = Executors.newSingleThreadExecutor(work -> {
        var thread = new Thread(work, "linknote-graph-layout");
        thread.setDaemon(true);
        return thread;
    });
    private record LayoutKey(long vaultSession, long indexGeneration, long requestNumber) { }
    private long vaultSession;
    private long indexGeneration;
    private long requestNumber;
    private LayoutKey activeLayout;
    private Future<?> pending;
    private UUID selected;
    private boolean active;

    public NoteGraphView(Consumer<Note> openNote, Runnable openHelp, Runnable back) {
        this.openNote = openNote;
        setId("note-graph");
        getStyleClass().addAll("workspace", "graph-view");
        var heading = new Label("笔记图谱");
        heading.getStyleClass().add("section-title");
        summary.setId("graph-summary");
        summary.getStyleClass().add("secondary");
        layoutStatus.setId("graph-layout-status");
        layoutStatus.getStyleClass().add("secondary");
        relayout = control("重新布局", "graph-relayout", this::relayoutGraph);
        zoomIn = control("+", "graph-zoom-in", () -> zoom(scale.getX() * 1.2));
        zoomOut = control("−", "graph-zoom-out", () -> zoom(scale.getX() / 1.2));
        zoomIn.setAccessibleText("放大图谱");
        zoomOut.setAccessibleText("缩小图谱");
        var help = control("帮助", "graph-help", openHelp);
        var exit = control("← 返回编辑", "graph-back", back);
        exit.getStyleClass().add("primary");
        var controls = new HBox(9, exit, heading, summary, relayout, zoomOut, zoomIn, layoutStatus, help);
        controls.setAlignment(Pos.CENTER_LEFT);
        hint.setId("graph-hint");
        hint.setWrapText(true);
        hint.getStyleClass().add("secondary");
        var header = new VBox(7, controls, hint);
        header.getStyleClass().add("graph-header");
        setTop(header);
        canvas.getTransforms().add(scale);
        scroll.setPannable(true);
        scroll.getStyleClass().add("graph-scroll");
        notice.getStyleClass().add("secondary");
        noticePane.getStyleClass().add("graph-surface");
    }

    public void showGraph(long session, long generation, List<Note> notes, LinkIndex index) {
        invalidateLayout();
        if (vaultSession != session) {
            zoom(1);
        }
        vaultSession = session;
        indexGeneration = generation;
        active = true;
        selected = null;
        boolean exceedsLimit = notes.size() > MAX_NOTES;
        relayout.setDisable(exceedsLimit || notes.isEmpty());
        zoomIn.setDisable(exceedsLimit || notes.isEmpty());
        zoomOut.setDisable(exceedsLimit || notes.isEmpty());
        layoutStatus.setText("");
        if (exceedsLimit) {
            summary.setText(notes.size() + " 篇笔记");
            hint.setText("编辑、搜索与反链仍可使用。");
            notice.setText("图谱最多显示 " + MAX_NOTES + " 篇笔记。当前目录有 " + notes.size() + " 篇。");
            canvas.setGraph(Map.of(), Set.of());
            setCenter(noticePane);
            return;
        }

        Map<UUID, Button> nodes = new LinkedHashMap<>();
        for (Note note : notes) {
            var button = new Button(note.title());
            button.setManaged(false);
            button.getStyleClass().add("graph-node");
            String kind = note.isPaper() ? "Paper" : "普通笔记";
            if (note.isPaper()) {
                button.getStyleClass().add("graph-paper-node");
            }
            button.setTooltip(new Tooltip(note.title() + " · " + kind + "\n" + note.path().getFileName()));
            button.setOnAction(event -> openNote.accept(note));
            bindPointer(note, button);
            nodes.put(note.id(), button);
        }
        Set<LinkIndex.Edge> edges = Set.copyOf(index.edges().stream()
                .filter(edge -> !edge.sourceId().equals(edge.targetId())
                        && nodes.containsKey(edge.sourceId()) && nodes.containsKey(edge.targetId())).toList());
        summary.setText(nodes.size() + " 篇笔记 · " + edges.size() + " 条关联");
        hint.setText(edges.isEmpty()
                ? "返回编辑并写入 [[另一篇笔记的标题]]，保存后即可看到第一条关联。双击节点可打开笔记。"
                : "双击节点打开笔记，拖动节点调整位置。用 − 和 + 缩放。");
        canvas.setGraph(nodes, edges);
        setCenter(scroll);
        if (!nodes.isEmpty()) {
            relayoutGraph();
        }
    }

    public void leave() {
        active = false;
        invalidateLayout();
    }

    public void close() {
        leave();
        worker.shutdownNow();
    }

    private void invalidateLayout() {
        activeLayout = null;
        if (pending != null) {
            pending.cancel(true);
            pending = null;
        }
    }

    private void relayoutGraph() {
        invalidateLayout();
        var key = new LayoutKey(vaultSession, indexGeneration, ++requestNumber);
        activeLayout = key;
        var ids = List.copyOf(canvas.nodes.keySet());
        var edges = canvas.edges;
        var bounds = canvas.bounds;
        layoutStatus.setText("正在布局");
        pending = worker.submit(() -> {
            try {
                var positions = GraphLayout.calculate(ids, edges, bounds);
                Platform.runLater(() -> finishLayout(key, positions));
            } catch (CancellationException cancelled) {
                // Superseded requests have no result to apply.
            } catch (RuntimeException failure) {
                Platform.runLater(() -> finishLayout(key, null));
            }
        });
    }

    private void finishLayout(LayoutKey key, Map<UUID, Point2D> positions) {
        if (!active || !key.equals(activeLayout)) {
            return;
        }
        pending = null;
        if (positions != null) {
            canvas.centers = new HashMap<>(positions);
            canvas.requestLayout();
        }
        layoutStatus.setText(positions == null ? "自动布局失败，保留当前布局" : "布局完成");
    }

    private void bindPointer(Note note, Button button) {
        button.addEventFilter(javafx.scene.input.MouseEvent.MOUSE_PRESSED, event -> {
            if (event.getButton() == MouseButton.PRIMARY) {
                if (selected != null) {
                    canvas.nodes.get(selected).pseudoClassStateChanged(SELECTED, false);
                }
                selected = note.id();
                button.pseudoClassStateChanged(SELECTED, true);
                button.requestFocus();
                event.consume();
            }
        });
        button.addEventFilter(javafx.scene.input.MouseEvent.MOUSE_DRAGGED, event -> {
            if (event.isPrimaryButtonDown() && !event.isStillSincePress()) {
                invalidateLayout();
                layoutStatus.setText("");
                var pointer = canvas.sceneToLocal(event.getSceneX(), event.getSceneY());
                canvas.centers.put(note.id(), canvas.bounds.clamp(pointer));
                canvas.requestLayout();
                event.consume();
            }
        });
        button.addEventFilter(javafx.scene.input.MouseEvent.MOUSE_CLICKED, event -> {
            if (event.getButton() == MouseButton.PRIMARY && event.isStillSincePress() && event.getClickCount() == 2) {
                openNote.accept(note);
                event.consume();
            }
        });
    }

    private void zoom(double value) {
        double level = Math.clamp(value, 0.45, 2.4);
        scale.setX(level);
        scale.setY(level);
    }

    private static Button control(String caption, String id, Runnable action) {
        var button = new Button(caption);
        button.setId(id);
        button.setOnAction(event -> action.run());
        return button;
    }

    private static final class GraphCanvas extends Pane {
        private static final double NODE_WIDTH = 140;
        private static final double NODE_HEIGHT = 44;
        private final Canvas arrows = new Canvas();
        private Map<UUID, Button> nodes = Map.of();
        private Set<LinkIndex.Edge> edges = Set.of();
        private GraphLayout.Bounds bounds = GraphLayout.Bounds.forCount(0);
        private Map<UUID, Point2D> centers = new HashMap<>();

        private GraphCanvas() {
            getStyleClass().add("graph-surface");
            arrows.setManaged(false);
            arrows.setMouseTransparent(true);
        }

        private void setGraph(Map<UUID, Button> nodes, Set<LinkIndex.Edge> edges) {
            this.nodes = nodes;
            this.edges = edges;
            bounds = GraphLayout.Bounds.forCount(nodes.size());
            centers = GraphLayout.initial(List.copyOf(nodes.keySet()), bounds);
            var children = new java.util.ArrayList<javafx.scene.Node>();
            children.add(arrows);
            children.addAll(nodes.values());
            getChildren().setAll(children);
            setPrefSize(bounds.width(), bounds.height());
            requestLayout();
        }

        @Override
        protected void layoutChildren() {
            arrows.setWidth(getWidth());
            arrows.setHeight(getHeight());
            GraphicsContext graphics = arrows.getGraphicsContext2D();
            graphics.clearRect(0, 0, getWidth(), getHeight());
            graphics.setStroke(Color.web("#648277"));
            graphics.setFill(Color.web("#648277"));
            graphics.setLineWidth(1.8);

            nodes.forEach((id, node) -> {
                Point2D center = centers.get(id);
                node.resizeRelocate(center.getX() - NODE_WIDTH / 2, center.getY() - NODE_HEIGHT / 2,
                        NODE_WIDTH, NODE_HEIGHT);
            });
            for (LinkIndex.Edge edge : edges) {
                Point2D source = centers.get(edge.sourceId());
                Point2D target = centers.get(edge.targetId());
                boolean reciprocal = edges.contains(new LinkIndex.Edge(edge.targetId(), edge.sourceId()));
                drawArrow(graphics, source, target, reciprocal);
            }
        }

        private static void drawArrow(GraphicsContext graphics, Point2D source, Point2D target, boolean reciprocal) {
            Point2D delta = target.subtract(source);
            if (delta.magnitude() < 1) {
                return;
            }
            Point2D direction = delta.normalize();
            Point2D normal = new Point2D(-direction.getY(), direction.getX());
            Point2D shift = reciprocal ? normal.multiply(5) : Point2D.ZERO;
            double clearance = Math.min((NODE_WIDTH / 2 + 6) / Math.abs(direction.getX()),
                    (NODE_HEIGHT / 2 + 6) / Math.abs(direction.getY()));
            if (delta.magnitude() < 2 * clearance + 10) {
                return;
            }
            Point2D start = source.add(direction.multiply(clearance)).add(shift);
            Point2D tip = target.subtract(direction.multiply(clearance)).add(shift);
            Point2D base = tip.subtract(direction.multiply(9));
            Point2D left = base.add(normal.multiply(4));
            Point2D right = base.subtract(normal.multiply(4));
            graphics.strokeLine(start.getX(), start.getY(), base.getX(), base.getY());
            graphics.fillPolygon(new double[]{tip.getX(), left.getX(), right.getX()},
                    new double[]{tip.getY(), left.getY(), right.getY()}, 3);
        }
    }
}
