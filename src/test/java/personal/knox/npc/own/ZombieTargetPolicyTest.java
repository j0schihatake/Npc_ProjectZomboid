package personal.knox.npc.own;

public final class ZombieTargetPolicyTest {
    public static void run() {
        assert ZombieTargetPolicy.choose(false, false, 8, 4, 12, 16) == ZombieTargetPolicy.Choice.OWN_NPC;
        assert ZombieTargetPolicy.choose(false, false, 2, 5, 12, 16) == ZombieTargetPolicy.Choice.OWN_NPC
                : "Nearby companion shares zombie pressure";
        assert ZombieTargetPolicy.choose(false, false, 2, 6, 12, 16) == ZombieTargetPolicy.Choice.PLAYER;
        assert ZombieTargetPolicy.choose(true, false, 1, 15, 12, 16) == ZombieTargetPolicy.Choice.KEEP
                : "Do not flicker away from an already chased NPC";
        assert ZombieTargetPolicy.choose(false, true, 1, 1, 12, 16) == ZombieTargetPolicy.Choice.KEEP
                : "Never steal a non-player target";
        try { ZombieTargetPolicy.choose(false, false, -1, 1, 12, 16); throw new AssertionError("Invalid accepted"); }
        catch (IllegalArgumentException expected) { }
        System.out.println("Zombie target policy tests passed: acquire, player priority, retention, foreign target and invalid input.");
    }
}
