package personal.knox.npc.own;

import java.util.List;
import personal.knox.npc.NpcState;

public final class OwnNpcRuntimePolicyTest {
    private OwnNpcRuntimePolicyTest() { }

    public static void run() {
        var state = new NpcState(100, 0, 0, 0, 1, false, false,
                NpcState.Role.SCAVENGER, NpcState.Task.FOLLOW);
        var start = new OwnNpcAgent("debug#1", "own", 0, 0, 0, 0, 0, 0, state);
        var proxy = new OwnNpcAgent("player-squad#1", "own", 0, 0, 0, 0, 0, 0, state);
        assert OwnNpcRuntimePolicy.hasStartingCompanions(List.of(start));
        assert !OwnNpcRuntimePolicy.hasStartingCompanions(List.of(proxy));
        assert OwnNpcRuntimePolicy.isStartingCompanion(start);
        assert !OwnNpcRuntimePolicy.isStartingCompanion(proxy);
        assert !OwnNpcRuntimePolicy.isStartingCompanion(null);
        try { OwnNpcRuntimePolicy.hasStartingCompanions(null); throw new AssertionError("Null accepted"); }
        catch (IllegalArgumentException expected) { }
        System.out.println("Own-NPC runtime policy tests passed: start companions prevent duplicate proxy bodies.");
    }
}
