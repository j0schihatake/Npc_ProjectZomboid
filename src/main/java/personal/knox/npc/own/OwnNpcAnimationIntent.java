package personal.knox.npc.own;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;

/**
 * Game-thread bridge from Java locomotion to B42's read-only player-motion
 * callback. It never observes player input and it owns no AI decisions.
 */
final class OwnNpcAnimationIntent {
    private static final Map<Object, Boolean> MOVING =
            Collections.synchronizedMap(new IdentityHashMap<>());

    static void register(Object body) { if (body != null) MOVING.put(body, false); }
    static void unregister(Object body) { if (body != null) MOVING.remove(body); }
    static boolean registered(Object body) { return body != null && MOVING.containsKey(body); }
    static boolean moving(Object body) { return Boolean.TRUE.equals(MOVING.get(body)); }
    static void setMoving(Object body, boolean moving) {
        if (body != null && MOVING.containsKey(body)) MOVING.put(body, moving);
    }

    private OwnNpcAnimationIntent() { }
}
