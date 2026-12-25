package personal.knox.alife;

import java.util.ArrayList;
import java.util.List;

/**
 * Fair, bounded scheduler for strategic A-Life records.
 *
 * <p>The live game must never repeatedly spend a small frame budget on the
 * first entries in a registry.  This intentionally knows nothing about game
 * objects: callers supply their current stable ids and process the returned
 * ids.  The cursor advances only for granted work, so a zero budget is a true
 * no-op and a changing registry cannot make an old index unsafe.</p>
 */
public final class AlifeTickScheduler {
    private int cursor;

    /** Returns at most {@code budget} ids in circular registry order. */
    public List<String> take(List<String> ids, int budget) {
        if (ids == null || ids.isEmpty() || budget <= 0) return List.of();
        int size = ids.size();
        int count = Math.min(size, budget);
        int start = Math.floorMod(cursor, size);
        var selected = new ArrayList<String>(count);
        for (int offset = 0; offset < count; offset++) {
            String id = ids.get((start + offset) % size);
            if (id != null) selected.add(id);
        }
        cursor = (start + count) % size;
        return List.copyOf(selected);
    }

    /** Reset is used only for an explicitly new world/session. */
    public void reset() { cursor = 0; }
}
