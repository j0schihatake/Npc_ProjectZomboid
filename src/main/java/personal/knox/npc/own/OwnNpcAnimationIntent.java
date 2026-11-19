package personal.knox.npc.own;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;

/**
 * Game-thread bridge from Java locomotion to B42's read-only player-motion
 * callback. It never observes player input and it owns no AI decisions.
 */
final class OwnNpcAnimationIntent {
    /**
     * Java counterpart of Knox's pending movement controls.  It is deliberately
     * independent of game classes: a later ByteBuddy input bridge can consume
     * the same normalised vector without inventing a second controller.
     */
    record Motion(float x, float y, boolean running) {
        static final Motion STOPPED = new Motion(0f, 0f, false);
        boolean moving() { return x != 0f || y != 0f; }
    }
    private static final Map<Object, Motion> MOTION =
            Collections.synchronizedMap(new IdentityHashMap<>());

    static void register(Object body) { if (body != null) MOTION.put(body, Motion.STOPPED); }
    static void unregister(Object body) { if (body != null) MOTION.remove(body); }
    static boolean registered(Object body) { return body != null && MOTION.containsKey(body); }
    static boolean moving(Object body) {
        Motion motion = MOTION.get(body);
        return motion != null && motion.moving();
    }
    static Motion motion(Object body) { return MOTION.getOrDefault(body, Motion.STOPPED); }

    static void setMotion(Object body, float x, float y, boolean running) {
        if (body == null || !MOTION.containsKey(body)) return;
        float length = (float) Math.hypot(x, y);
        if (!Float.isFinite(length) || length < 1e-5f) {
            MOTION.put(body, Motion.STOPPED);
            return;
        }
        MOTION.put(body, new Motion(x / length, y / length, running));
    }

    static void setMoving(Object body, boolean moving) {
        if (body == null || !MOTION.containsKey(body)) return;
        if (!moving) {
            MOTION.put(body, Motion.STOPPED);
        } else if (!MOTION.get(body).moving()) {
            // A caller that only supplies a boolean retains legacy behaviour;
            // move() publishes the real vector before reaching this branch.
            MOTION.put(body, new Motion(1f, 0f, false));
        }
    }

    private OwnNpcAnimationIntent() { }
}
