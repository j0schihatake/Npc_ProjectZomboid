package personal.knox.npc.own;

import java.util.HashMap;
import java.util.Map;

/** Per-body path refresh gate; moving leaders must not restart every path each tick. */
final class OwnNpcPathRequests {
    private record Request(double x, double y, double z, long nanos) { }
    private final Map<String, Request> requests = new HashMap<>();

    boolean request(String id, double x, double y, double z, long now) {
        if (id == null || id.isBlank() || !Double.isFinite(x) || !Double.isFinite(y)
                || !Double.isFinite(z)) return false;
        Request last = requests.get(id);
        if (last != null && now >= last.nanos && now - last.nanos < 1_500_000_000L
                && Math.hypot(x - last.x, y - last.y) < 1.5 && Math.abs(z - last.z) < 0.4)
            return false;
        requests.put(id, new Request(x, y, z, now));
        return true;
    }

    void remove(String id) { requests.remove(id); }
}
