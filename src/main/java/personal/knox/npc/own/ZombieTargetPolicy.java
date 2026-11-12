package personal.knox.npc.own;

/** Pure, bounded target choice shared by runtime aggro and its tests. */
public final class ZombieTargetPolicy {
    public enum Choice { KEEP, OWN_NPC, PLAYER, NONE }
    private ZombieTargetPolicy() { }

    public static Choice choose(boolean currentOwnNpc, boolean currentOther,
                                double playerDistance, double ownNpcDistance,
                                double acquireRange, double retainRange) {
        if (!Double.isFinite(playerDistance) || !Double.isFinite(ownNpcDistance)
                || !Double.isFinite(acquireRange) || !Double.isFinite(retainRange)
                || playerDistance < 0 || ownNpcDistance < 0 || acquireRange < 0 || retainRange < acquireRange)
            throw new IllegalArgumentException("Invalid zombie target distances");
        if (currentOther) return Choice.KEEP;
        if (currentOwnNpc && ownNpcDistance <= retainRange) return Choice.KEEP;
        // Followers deliberately stay close to the player.  A strict
        // nearest-target rule therefore makes them almost invisible to zombies.
        // Allow a small combat margin so nearby companions can draw attacks,
        // defend themselves and give the player room to disengage.
        if (ownNpcDistance <= acquireRange && ownNpcDistance <= playerDistance + 3.0) return Choice.OWN_NPC;
        if (Double.isFinite(playerDistance)) return Choice.PLAYER;
        return Choice.NONE;
    }
}
