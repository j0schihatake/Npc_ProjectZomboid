package personal.knox.npc.own;

public final class OwnNpcCombatAwarenessTest {
    private OwnNpcCombatAwarenessTest() { }

    public static void run() {
        assert OwnNpcCombatAwareness.engage(true, OwnNpcOrder.HOLD, 50, 50, 50);
        assert OwnNpcCombatAwareness.engage(false, OwnNpcOrder.HOLD, 5, 50, 50);
        assert OwnNpcCombatAwareness.engage(false, OwnNpcOrder.FOLLOW, 20, 5, 10);
        assert !OwnNpcCombatAwareness.engage(false, OwnNpcOrder.HOLD, 20, 5, 10);
        assert !OwnNpcCombatAwareness.engage(false, OwnNpcOrder.FOLLOW, 20, 7, 10);
        assert !OwnNpcCombatAwareness.engage(false, OwnNpcOrder.FOLLOW, 20, 5, 15);
        assert !OwnNpcCombatAwareness.engage(true, OwnNpcOrder.FOLLOW, 4, 5, 15)
                : "A detached follower returns to its leader instead of pursuing";
        assert OwnNpcCombatAwareness.engage(true, OwnNpcOrder.FOLLOW, 1.5, 5, 15)
                : "A detached follower still defends itself at immediate range";
        try { OwnNpcCombatAwareness.engage(false, OwnNpcOrder.FOLLOW, -1, 1, 1); throw new AssertionError("Invalid distance accepted"); }
        catch (IllegalArgumentException expected) { }
        System.out.println("Own-NPC combat awareness tests passed: local and player-defense engagement bounded.");
    }
}
