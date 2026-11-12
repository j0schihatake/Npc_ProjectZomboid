package personal.knox.npc.own;

import java.util.List;
import personal.knox.npc.NpcState;

public final class OwnNpcBodySelectionTest {
    private static OwnNpcAgent agent(String id, String faction, double x, double y) {
        return new OwnNpcAgent(id, faction, x, y, 0, x, y, 0,
                new NpcState(100, 0, 0, 0, 1, false, false,
                        NpcState.Role.GUARD, NpcState.Task.FOLLOW));
    }

    public static void run() {
        var agents = List.of(agent("far", "other", 1, 1), agent("squad-far", "own", 8, 0),
                agent("squad-near", "own", 2, 0), agent("other-near", "other", 0, 1));
        var selected = OwnNpcBodySelection.select(agents, 0, 0, 2);
        assert selected.size() == 2 : "Physical body limit must be exact";
        assert selected.contains("squad-near") && selected.contains("squad-far")
                : "Followers must stay materialized before ambient NPCs";
        assert OwnNpcBodySelection.select(agents, 0, 0, 3).contains("other-near")
                : "Free slots select nearest ambient NPCs";
        assert OwnNpcBodySelection.select(agents, 0, 0, 1, java.util.Set.of("far")).contains("far")
                : "Explicitly pinned test or player-commanded bodies survive the cap";
        try { OwnNpcBodySelection.select(null, 0, 0, 1); throw new AssertionError("Null accepted"); }
        catch (IllegalArgumentException expected) { }
        System.out.println("Own-NPC body selection tests passed: cap, squad priority, distance and invalid input.");
    }
}
