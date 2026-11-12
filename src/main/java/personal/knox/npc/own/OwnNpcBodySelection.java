package personal.knox.npc.own;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Selects the small, physical part of a larger strategic population. */
public final class OwnNpcBodySelection {
    private OwnNpcBodySelection() { }

    public static Set<String> select(List<OwnNpcAgent> agents, double playerX, double playerY, int limit) {
        return select(agents, playerX, playerY, limit, Set.of());
    }

    public static Set<String> select(List<OwnNpcAgent> agents, double playerX, double playerY, int limit,
                                     Set<String> pinnedIds) {
        if (agents == null || !Double.isFinite(playerX + playerY) || limit < 1)
            throw new IllegalArgumentException("Invalid body selection");
        if (pinnedIds == null) throw new IllegalArgumentException("Missing pinned ids");
        var ordered = new ArrayList<>(agents);
        ordered.sort(Comparator
                .comparingInt((OwnNpcAgent agent) -> pinnedIds.contains(agent.id()) ? 0
                        : "own".equals(agent.factionId()) ? 1 : 2)
                .thenComparingDouble(agent -> distanceSq(agent, playerX, playerY))
                .thenComparing(OwnNpcAgent::id));
        var ids = new LinkedHashSet<String>();
        for (var agent : ordered) {
            if (ids.size() >= limit) break;
            ids.add(agent.id());
        }
        return ids;
    }

    private static double distanceSq(OwnNpcAgent agent, double x, double y) {
        double dx = agent.x() - x, dy = agent.y() - y;
        return dx * dx + dy * dy;
    }
}
