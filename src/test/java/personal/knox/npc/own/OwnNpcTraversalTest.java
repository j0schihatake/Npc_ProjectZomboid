package personal.knox.npc.own;

public final class OwnNpcTraversalTest {
    public static void run() {
        assert OwnNpcTraversal.canUse(OwnNpcTraversal.Kind.WINDOW, false, true, false, 1, true, false);
        assert !OwnNpcTraversal.canUse(OwnNpcTraversal.Kind.WINDOW, false, true, false, 1, false, false);
        assert OwnNpcTraversal.canUse(OwnNpcTraversal.Kind.HIGH_FENCE, false, true, false, 1, false, true);
        assert !OwnNpcTraversal.canUse(OwnNpcTraversal.Kind.HIGH_FENCE, false, true, true, 1, false, true);
        assert OwnNpcTraversal.canUse(OwnNpcTraversal.Kind.ROPE, true, true, false, 0.5, false, false);
        assert !OwnNpcTraversal.canUse(OwnNpcTraversal.Kind.ROPE, false, true, false, 0.5, false, false);
        assert OwnNpcTraversal.canUse(OwnNpcTraversal.Kind.STAIRS, false, true, false, 0.5, false, false);
        assert OwnNpcTraversal.plan(OwnNpcTraversal.Kind.STAIRS, false).seconds() == 1.0;
        assert OwnNpcTraversal.plan(OwnNpcTraversal.Kind.HIGH_FENCE, false).seconds() > 1;
        assert OwnNpcBodyAdapter.canOpenDoor(true, false, false, false)
                : "An unlocked unbarricaded door is a valid traversal edge";
        assert !OwnNpcBodyAdapter.canOpenDoor(true, false, true, false)
                && !OwnNpcBodyAdapter.canOpenDoor(true, false, false, true)
                && !OwnNpcBodyAdapter.canOpenDoor(false, false, false, false)
                : "Locked, barricaded and non-door thumpables must not be opened";
        assert OwnNpcBodyAdapter.isAdjacentEdge(10.2, 20.8, 11.0, 21.0)
                && !OwnNpcBodyAdapter.isAdjacentEdge(10.2, 20.8, 13.0, 21.0)
                && !OwnNpcBodyAdapter.isAdjacentEdge(10.2, 20.8, 10.3, 20.9)
                : "A window/fence action must be started only at its adjacent grid edge";
        assert !OwnNpcBodyAdapter.fenceAttemptExpired(1_000_000_000L, 5_999_999_999L)
                && OwnNpcBodyAdapter.fenceAttemptExpired(1_000_000_000L, 6_000_000_000L)
                && !OwnNpcBodyAdapter.fenceAttemptExpired(6_000_000_000L, 1_000_000_000L)
                : "A failed fence action waits once, then triggers a bounded replan";
        assert OwnNpcBodyAdapter.physicalTraversalEdge(10.2, 20.8, 0, 11.0, 20.1)
                .equals(OwnNpcBodyAdapter.physicalTraversalEdge(11.0, 20.1, 0, 10.2, 20.8))
                : "Window queue reservation must be shared by both directions of one physical edge";
        double[] queueA = OwnNpcBodyAdapter.traversalQueueOffset("companion-a", 10, 20, 11, 20);
        double[] queueB = OwnNpcBodyAdapter.traversalQueueOffset("companion-b", 10, 20, 11, 20);
        assert Math.abs(queueA[0] - 10.5) < 0.001 && Math.abs(queueB[0] - 10.5) < 0.001
                && Math.abs(queueA[1] - 20.5) > 0.1 && Math.abs(queueB[1] - 20.5) > 0.1
                : "Window waiters must stage sideways, not into the occupied edge";
        assert OwnNpcBodyAdapter.traversalQueueOffset("companion-a", 10, 20, 11, 20)[1] == queueA[1]
                : "A waiter's staging point must be stable between movement pulses";
        assert OwnNpcBodyAdapter.reservationCompletedBy("companion-a", false, 11, 20, 0,
                "companion-a", 11, 20, 0)
                && !OwnNpcBodyAdapter.reservationCompletedBy("companion-b", false, 11, 20, 0,
                        "companion-a", 11, 20, 0)
                && !OwnNpcBodyAdapter.reservationCompletedBy("companion-a", true, 11, 20, 0,
                        "companion-a", 11, 20, 0)
                : "Only a completed traversal by its owner may release the shared edge";
        try { OwnNpcTraversal.plan(OwnNpcTraversal.Kind.ROPE, false); throw new AssertionError("Rope without rope accepted"); }
        catch (IllegalStateException expected) { }
        System.out.println("Own-NPC traversal tests passed: window, fence, rope, hands, injury and rope requirement.");
    }
}
