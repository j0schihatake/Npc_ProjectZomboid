package personal.knox.npc.own;

/** Pure, bounded target choice shared by runtime aggro and its tests. */
public final class ZombieTargetPolicy {
    public enum Choice { KEEP, OWN_NPC, PLAYER, NONE }
    /** A small world-space margin prevents a moving target tie from resetting B42's path every scan. */
    static final double SWITCH_HYSTERESIS = 1.5;
    private ZombieTargetPolicy() { }

    public static Choice choose(boolean currentOwnNpc, boolean currentOther,
                                double playerDistance, double ownNpcDistance,
                                double acquireRange, double retainRange) {
        return choose(currentOwnNpc, currentOther, playerDistance, ownNpcDistance,
                0, 0, acquireRange, retainRange, Integer.MAX_VALUE);
    }

    /**
     * Chooses the nearest living candidate that is not already surrounded.
     * Targeter counts include zombies that have already selected their target
     * in this local pass; the cap is an anti-pile-up guard, not a squad rule.
     */
    public static Choice choose(boolean currentOwnNpc, boolean currentOther,
                                double playerDistance, double ownNpcDistance,
                                int playerTargeters, int ownNpcTargeters,
                                double acquireRange, double retainRange, int targeterCap) {
        return choose(currentOwnNpc, false, currentOther, playerDistance, ownNpcDistance,
                playerTargeters, ownNpcTargeters, acquireRange, retainRange, targeterCap);
    }

    /**
     * Same policy with an explicit player-target bit.  The old overload stays
     * for callers that only know whether a target is one of our NPC bodies.
     */
    public static Choice choose(boolean currentOwnNpc, boolean currentPlayer, boolean currentOther,
                                double playerDistance, double ownNpcDistance,
                                int playerTargeters, int ownNpcTargeters,
                                double acquireRange, double retainRange, int targeterCap) {
        if (!Double.isFinite(playerDistance) || !Double.isFinite(ownNpcDistance)
                || !Double.isFinite(acquireRange) || !Double.isFinite(retainRange)
                || playerDistance < 0 || ownNpcDistance < 0 || acquireRange < 0 || retainRange < acquireRange
                || playerTargeters < 0 || ownNpcTargeters < 0 || targeterCap < 1)
            throw new IllegalArgumentException("Invalid zombie target distances");
        if (currentOther) return Choice.KEEP;
        boolean ownAvailable = ownNpcDistance <= acquireRange && ownNpcTargeters < targeterCap;
        boolean playerAvailable = playerTargeters < targeterCap;
        // A companion is a real living target, not a protected party token:
        // keep the present chase only while it remains the nearest available
        // target.  Otherwise a zombie should naturally turn to the nearer
        // player.  The retain range only protects a target when everybody
        // else is already crowded or out of acquisition range.
        if (currentOwnNpc && ownNpcDistance <= retainRange && ownNpcTargeters <= targeterCap
                && (!playerAvailable || ownNpcDistance <= playerDistance + SWITCH_HYSTERESIS)) return Choice.KEEP;
        // Player and companion targets are both living engine characters. A
        // near-tie must keep its current B42 route; otherwise tiny movement
        // jitter flips target every aggro slice and causes a zombie to ram a
        // wall/window while PathFind continually restarts.
        if (currentPlayer && playerDistance <= retainRange
                && (!ownAvailable || playerDistance <= ownNpcDistance + SWITCH_HYSTERESIS)) return Choice.KEEP;
        if (ownAvailable && (!playerAvailable || ownNpcDistance <= playerDistance)) return Choice.OWN_NPC;
        if (playerAvailable) return Choice.PLAYER;
        if (currentOwnNpc && ownNpcDistance <= retainRange) return Choice.KEEP;
        return Choice.NONE;
    }
}
