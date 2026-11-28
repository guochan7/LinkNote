package linknote.ui;

import javafx.geometry.Point2D;
import linknote.links.LinkIndex;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;

/** Computes positions from an immutable graph snapshot without touching JavaFX controls. */
final class GraphLayout {
    private static final int STEPS = 100;
    private static final double MARGIN = 90;
    private static final double LENGTH = 190;

    record Bounds(double width, double height) {
        static Bounds forCount(int count) {
            double side = Math.ceil(Math.sqrt(count)) * LENGTH + 2 * MARGIN;
            return new Bounds(Math.max(580, side), Math.max(400, side * 0.85));
        }

        Point2D clamp(Point2D point) {
            return new Point2D(Math.clamp(point.getX(), MARGIN, width - MARGIN),
                    Math.clamp(point.getY(), MARGIN, height - MARGIN));
        }
    }

    static Map<UUID, Point2D> initial(List<UUID> ids, Bounds bounds) {
        Map<UUID, Point2D> positions = new LinkedHashMap<>();
        int columns = (int) Math.ceil(Math.sqrt(ids.size()));
        for (int i = 0; i < ids.size(); i++) {
            int row = i / columns;
            int countInRow = Math.min(columns, ids.size() - row * columns);
            positions.put(ids.get(i), new Point2D(bounds.width / 2 + (i % columns - (countInRow - 1) / 2.0) * LENGTH,
                    bounds.height / 2 + (row - ((ids.size() - 1) / columns) / 2.0) * LENGTH * 0.8));
        }
        return positions;
    }

    static Map<UUID, Point2D> calculate(List<UUID> ids, Set<LinkIndex.Edge> edges, Bounds bounds) {
        var initial = initial(ids, bounds);
        var indices = new HashMap<UUID, Integer>();
        int size = ids.size();
        Point2D[] positions = initial.values().toArray(Point2D[]::new);
        Point2D[] velocity = new Point2D[size];
        for (int i = 0; i < size; i++) {
            indices.put(ids.get(i), i);
            velocity[i] = Point2D.ZERO;
        }
        var springs = edges.stream().filter(edge -> !edge.sourceId().equals(edge.targetId()))
                .map(edge -> new Spring(indices.get(edge.sourceId()), indices.get(edge.targetId())))
                .distinct().sorted().toList();
        Point2D center = new Point2D(bounds.width / 2, bounds.height / 2);
        for (int step = 0; step < STEPS; step++) {
            if (Thread.currentThread().isInterrupted()) {
                throw new CancellationException();
            }
            Point2D[] forces = new Point2D[size];
            for (int i = 0; i < size; i++) {
                forces[i] = center.subtract(positions[i]).multiply(0.035);
            }
            for (int i = 0; i < size; i++) {
                for (int j = i + 1; j < size; j++) {
                    Point2D delta = difference(positions[i], positions[j], i, j);
                    double distance = delta.magnitude();
                    Point2D force = delta.normalize().multiply(720000 / (distance * distance));
                    forces[i] = forces[i].add(force);
                    forces[j] = forces[j].subtract(force);
                }
            }
            for (Spring spring : springs) {
                int a = spring.first;
                int b = spring.second;
                Point2D delta = difference(positions[a], positions[b], a, b);
                Point2D force = delta.normalize().multiply((delta.magnitude() - LENGTH) * 0.09);
                forces[a] = forces[a].subtract(force);
                forces[b] = forces[b].add(force);
            }
            for (int i = 0; i < size; i++) {
                Point2D next = velocity[i].add(forces[i]).multiply(0.62);
                velocity[i] = next.magnitude() > 18 ? next.normalize().multiply(18) : next;
                positions[i] = bounds.clamp(positions[i].add(velocity[i]));
            }
        }
        for (int i = 0; i < size; i++) {
            initial.put(ids.get(i), positions[i]);
        }
        return Map.copyOf(initial);
    }

    private record Spring(int first, int second) implements Comparable<Spring> {
        private Spring(int first, int second) {
            this.first = Math.min(first, second);
            this.second = Math.max(first, second);
        }

        @Override
        public int compareTo(Spring other) {
            int order = Integer.compare(first, other.first);
            return order == 0 ? Integer.compare(second, other.second) : order;
        }
    }

    private static Point2D difference(Point2D a, Point2D b, int first, int second) {
        Point2D delta = a.subtract(b);
        if (delta.magnitude() >= 16) {
            return delta;
        }
        if (delta.magnitude() > 0.001) {
            return delta.normalize().multiply(16);
        }
        double angle = (first * 13 + second * 37) * 0.31;
        return new Point2D(Math.cos(angle) * 16, Math.sin(angle) * 16);
    }
}
