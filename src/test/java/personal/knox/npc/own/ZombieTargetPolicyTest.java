package personal.knox.npc.own;

public final class ZombieTargetPolicyTest {
    public static void run() {
        assert ZombieTargetPolicy.choose(false, false, 8, 4, 12, 16) == ZombieTargetPolicy.Choice.OWN_NPC;
        assert ZombieTargetPolicy.choose(false, false, 2, 5, 12, 16) == ZombieTargetPolicy.Choice.PLAYER
                : "The closer living player wins without an artificial NPC margin";
        assert ZombieTargetPolicy.choose(false, false, 8, 4, 0, 3, 12, 16, 3)
                == ZombieTargetPolicy.Choice.PLAYER
                : "A surrounded companion is skipped for the next available living target";
        assert ZombieTargetPolicy.choose(false, false, 8, 4, 3, 0, 12, 16, 3)
                == ZombieTargetPolicy.Choice.OWN_NPC
                : "An overloaded player leaves room for a closer companion";
        assert ZombieTargetPolicy.choose(true, false, 1, 15, 12, 16) == ZombieTargetPolicy.Choice.PLAYER
                : "A closer living player takes priority over a distant retained NPC";
        assert ZombieTargetPolicy.choose(true, false, 8, 4, 12, 16) == ZombieTargetPolicy.Choice.KEEP
                : "Keep a current companion target while it remains the nearest living target";
        assert ZombieTargetPolicy.choose(false, true, false, 5, 4.2, 0, 0, 12, 16, 3)
                == ZombieTargetPolicy.Choice.KEEP
                : "A current player target is not replaced by a near-tie companion";
        assert ZombieTargetPolicy.choose(false, true, false, 8, 4, 0, 0, 12, 16, 3)
                == ZombieTargetPolicy.Choice.OWN_NPC
                : "A materially nearer companion still becomes the target";
        assert ZombieTargetPolicy.choose(true, false, false, 4.8, 5.2, 0, 0, 12, 16, 3)
                == ZombieTargetPolicy.Choice.KEEP
                : "A current companion target retains a near-tie player race";
        assert ZombieTargetPolicy.choose(false, true, 1, 1, 12, 16) == ZombieTargetPolicy.Choice.KEEP
                : "Never steal a non-player target";
        try { ZombieTargetPolicy.choose(false, false, -1, 1, 12, 16); throw new AssertionError("Invalid accepted"); }
        catch (IllegalArgumentException expected) { }
        try { ZombieTargetPolicy.choose(false, false, 1, 1, 0, 0, 12, 16, 0); throw new AssertionError("Invalid cap accepted"); }
        catch (IllegalArgumentException expected) { }
        System.out.println("Zombie target policy tests passed: nearest living target, crowd cap, retention, foreign target and invalid input.");
    }
}
