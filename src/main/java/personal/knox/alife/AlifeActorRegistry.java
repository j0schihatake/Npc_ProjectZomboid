package personal.knox.alife;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Bounded in-memory actor registry. Game adapters may replace a body, but they
 * may not silently reuse an actor identity or overwrite a newer lifecycle.
 */
public final class AlifeActorRegistry {
    private final Map<String, AlifeActorRecord> actors = new LinkedHashMap<>();

    public synchronized AlifeActorRecord observe(String id, String factionId,
                                                  double x, double y, double z) {
        var previous = actors.get(id);
        if (previous == null) {
            var created = new AlifeActorRecord(id, factionId, 1, 1,
                    AlifeActorRecord.Lifecycle.DORMANT, x, y, z);
            actors.put(id, created);
            return created;
        }
        if (!previous.factionId().equals(factionId))
            throw new IllegalArgumentException("Actor faction cannot change");
        if (previous.lifecycle() == AlifeActorRecord.Lifecycle.DEAD) return previous;
        if (samePosition(previous, x, y, z)) return previous;
        var moved = previous.next(previous.lifecycle(), x, y, z);
        actors.put(id, moved);
        return moved;
    }

    public synchronized boolean transition(String id, long expectedRevision,
                                           AlifeActorRecord.Lifecycle lifecycle) {
        var previous = actors.get(id);
        if (previous == null || previous.revision() != expectedRevision || lifecycle == null) return false;
        if (previous.lifecycle() == AlifeActorRecord.Lifecycle.DEAD) return false;
        actors.put(id, previous.next(lifecycle, previous.x(), previous.y(), previous.z()));
        return true;
    }

    public synchronized AlifeActorRecord get(String id) { return actors.get(id); }
    public synchronized int size() { return actors.size(); }
    public synchronized List<AlifeActorRecord> snapshot() { return List.copyOf(actors.values()); }
    public synchronized void clear() { actors.clear(); }

    private static boolean samePosition(AlifeActorRecord record, double x, double y, double z) {
        return Double.compare(record.x(), x) == 0 && Double.compare(record.y(), y) == 0
                && Double.compare(record.z(), z) == 0;
    }
}
