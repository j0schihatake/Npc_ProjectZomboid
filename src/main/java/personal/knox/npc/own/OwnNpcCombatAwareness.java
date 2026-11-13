package personal.knox.npc.own;

/** Bounded local combat gate: followers protect themselves and their player without world scans. */
public final class OwnNpcCombatAwareness {
    private OwnNpcCombatAwareness() { }

    public static boolean engage(boolean alerted, OwnNpcOrder order, double npcToZombie,
                                 double playerToZombie, double npcToPlayer) {
        if (!Double.isFinite(npcToZombie) || !Double.isFinite(playerToZombie) || !Double.isFinite(npcToPlayer)
                || npcToZombie < 0 || playerToZombie < 0 || npcToPlayer < 0)
            throw new IllegalArgumentException("Invalid combat awareness distances");
        // A follower is an individual in a small local combat bubble, not a
        // detached autonomous raider.  Once it is far behind the leader it
        // breaks contact and regroups, except for immediate self-defence.
        if (order == OwnNpcOrder.FOLLOW && npcToPlayer > 14.0 && npcToZombie > 2.0) return false;
        if (alerted) return true;
        if (npcToZombie <= 5.5) return true;
        // A follower can assist against a zombie pressuring the player, while
        // remaining close enough to return to formation rather than wandering.
        return order == OwnNpcOrder.FOLLOW && playerToZombie <= 6.0 && npcToPlayer <= 14.0;
    }
}
