package linknote.ui;

import linknote.links.LinkIndex;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class GraphLayoutTest {
    @Test
    void positionsEmptyIsolatedAndConnectedGraphsWithFiniteDeterministicCoordinates() {
        assertTrue(GraphLayout.calculate(List.of(), Set.of(), GraphLayout.Bounds.forCount(0)).isEmpty());
        var ids = IntStream.range(0, 100).mapToObj(index -> new UUID(0, index)).toList();
        var bounds = GraphLayout.Bounds.forCount(ids.size());
        var edges = Set.of(new LinkIndex.Edge(ids.get(0), ids.get(0)),
                new LinkIndex.Edge(ids.get(1), ids.get(2)), new LinkIndex.Edge(ids.get(2), ids.get(1)));
        var positions = GraphLayout.calculate(ids, edges, bounds);
        assertEquals(Set.copyOf(ids), positions.keySet());
        assertEquals(positions, GraphLayout.calculate(ids, edges, bounds));
        positions.values().forEach(point -> {
            assertTrue(Double.isFinite(point.getX()) && Double.isFinite(point.getY()));
            assertEquals(point, bounds.clamp(point));
        });
        assertNotEquals(positions.get(ids.get(1)), positions.get(ids.get(2)));
    }
}
