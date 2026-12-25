package personal.knox.npc.own;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.PriorityQueue;

/** Deterministic bounded A* for own NPCs; traversal costs come from the game adapter. */
public final class OwnNpcPathfinder {
    public record Point(int x, int y) {}
    private static final int[][] NEIGHBOR_STEPS = {
            {1, 0}, {-1, 0}, {0, 1}, {0, -1},
            {1, 1}, {1, -1}, {-1, 1}, {-1, -1}
    };
    private static final double DIAGONAL_COST = 1.41421356237;
    public interface Grid {
        boolean passable(int x, int y);
        default boolean canStep(int fx, int fy, int tx, int ty) { return passable(tx, ty); }
        default double cost(int x, int y) { return 0; }
    }

    private OwnNpcPathfinder() {}

    public static List<Point> find(int sx, int sy, int tx, int ty, Grid grid, int maxNodes) {
        if (grid == null || maxNodes <= 0) throw new IllegalArgumentException("Invalid path request");
        if (!grid.passable(sx, sy) || !grid.passable(tx, ty)) return List.of();
        long start = pack(sx, sy);
        long target = pack(tx, ty);
        var open = new PriorityQueue<Node>((a, b) -> {
            int compare = Double.compare(a.f, b.f);
            return compare != 0 ? compare : Long.compare(a.cell, b.cell);
        });
        // This method is on the visual navigation path.  Keeping coordinate
        // keys as Point records in three hash collections made every replan
        // allocate several short-lived objects per examined cell.  The small
        // primitive tables below retain exactly the same A* semantics while
        // using one packed x/y key and no boxed coordinate collections.
        int tableCapacity = tableCapacity(maxNodes);
        var best = new LongDoubleTable(tableCapacity);
        var closed = new LongSet(tableCapacity);
        var came = new LongLongTable(tableCapacity);
        open.add(new Node(start, 0, heuristic(sx, sy, tx, ty)));
        best.put(start, 0.0);
        int visited = 0;
        while (!open.isEmpty() && visited < maxNodes) {
            var current = open.poll();
            if (!closed.add(current.cell)) continue;
            visited++;
            if (current.cell == target) return reconstruct(came, target);
            int currentX = unpackX(current.cell);
            int currentY = unpackY(current.cell);
            for (var step : NEIGHBOR_STEPS) {
                int nextX = currentX + step[0];
                int nextY = currentY + step[1];
                long next = pack(nextX, nextY);
                if (closed.contains(next) || !grid.canStep(currentX, currentY, nextX, nextY)) continue;
                if (step[0] != 0 && step[1] != 0
                        && (!grid.canStep(currentX, currentY, currentX + step[0], currentY)
                        || !grid.canStep(currentX, currentY, currentX, currentY + step[1]))) continue;
                double g = current.g + (step[0] != 0 && step[1] != 0 ? DIAGONAL_COST : 1.0) + grid.cost(nextX, nextY);
                if (g >= best.getOrDefault(next, Double.MAX_VALUE)) continue;
                best.put(next, g);
                came.put(next, current.cell);
                open.add(new Node(next, g, g + heuristic(nextX, nextY, tx, ty)));
            }
        }
        return List.of();
    }

    private static List<Point> reconstruct(LongLongTable came, long target) {
        var path = new ArrayList<Point>();
        var current = target;
        while (true) {
            path.add(new Point(unpackX(current), unpackY(current)));
            if (!came.contains(current)) break;
            current = came.get(current);
        }
        Collections.reverse(path);
        return List.copyOf(path);
    }

    /**
     * Octile distance is admissible for our eight-direction grid: it never
     * overestimates a route whose diagonal step costs sqrt(2). Manhattan
     * distance can select a needlessly expensive detour around an entrance.
     */
    static double heuristic(int x, int y, int tx, int ty) {
        int dx = Math.abs(x - tx);
        int dy = Math.abs(y - ty);
        int diagonal = Math.min(dx, dy);
        return (dx + dy - 2.0 * diagonal) + DIAGONAL_COST * diagonal;
    }

    static long pack(int x, int y) { return ((long) x << 32) ^ (y & 0xffff_ffffL); }
    static int unpackX(long cell) { return (int) (cell >> 32); }
    static int unpackY(long cell) { return (int) cell; }

    private static int tableCapacity(int maxNodes) {
        long wanted = Math.max(16L, (long) maxNodes * 16L);
        int capacity = 1;
        while (capacity < wanted && capacity < (1 << 29)) capacity <<= 1;
        return capacity;
    }

    private static int slot(long key, int mask) {
        long mixed = key ^ (key >>> 33);
        mixed *= 0xff51afd7ed558ccdL;
        mixed ^= mixed >>> 33;
        return (int) mixed & mask;
    }

    private static final class LongSet {
        private final long[] keys;
        private final byte[] occupied;
        private final int mask;
        LongSet(int capacity) { keys = new long[capacity]; occupied = new byte[capacity]; mask = capacity - 1; }
        boolean contains(long key) {
            for (int index = slot(key, mask); occupied[index] != 0; index = (index + 1) & mask)
                if (keys[index] == key) return true;
            return false;
        }
        boolean add(long key) {
            for (int index = slot(key, mask); ; index = (index + 1) & mask) {
                if (occupied[index] == 0) { occupied[index] = 1; keys[index] = key; return true; }
                if (keys[index] == key) return false;
            }
        }
    }

    private static final class LongDoubleTable {
        private final long[] keys;
        private final double[] values;
        private final byte[] occupied;
        private final int mask;
        LongDoubleTable(int capacity) {
            keys = new long[capacity]; values = new double[capacity]; occupied = new byte[capacity]; mask = capacity - 1;
        }
        double getOrDefault(long key, double fallback) {
            for (int index = slot(key, mask); occupied[index] != 0; index = (index + 1) & mask)
                if (keys[index] == key) return values[index];
            return fallback;
        }
        void put(long key, double value) {
            for (int index = slot(key, mask); ; index = (index + 1) & mask) {
                if (occupied[index] == 0) { occupied[index] = 1; keys[index] = key; values[index] = value; return; }
                if (keys[index] == key) { values[index] = value; return; }
            }
        }
    }

    private static final class LongLongTable {
        private final long[] keys;
        private final long[] values;
        private final byte[] occupied;
        private final int mask;
        LongLongTable(int capacity) {
            keys = new long[capacity]; values = new long[capacity]; occupied = new byte[capacity]; mask = capacity - 1;
        }
        boolean contains(long key) {
            for (int index = slot(key, mask); occupied[index] != 0; index = (index + 1) & mask)
                if (keys[index] == key) return true;
            return false;
        }
        long get(long key) {
            for (int index = slot(key, mask); occupied[index] != 0; index = (index + 1) & mask)
                if (keys[index] == key) return values[index];
            throw new IllegalStateException("Missing parent");
        }
        void put(long key, long value) {
            for (int index = slot(key, mask); ; index = (index + 1) & mask) {
                if (occupied[index] == 0) { occupied[index] = 1; keys[index] = key; values[index] = value; return; }
                if (keys[index] == key) { values[index] = value; return; }
            }
        }
    }

    private record Node(long cell, double g, double f) {}
}
