package personal.knox.npc.own;

public final class OwnNpcPathRequestsTest {
    public static void run() {
        var gate = new OwnNpcPathRequests();
        assert gate.request("a", 10, 10, 0, 0);
        assert gate.request("b", 20, 20, 0, 0);
        assert !gate.request("a", 10, 10, 0, 1) : "Other NPC cannot reset cooldown";
        assert !gate.request("b", 20, 20, 0, 2);
        assert !gate.request("a", 10.1, 10.1, 0, 3) : "Leader drift must not restart path";
        assert gate.request("a", 10, 10, 0, 1_500_000_000L);
        assert gate.request("a", 13, 10, 0, 1_500_000_001L) : "Material goal change";
        assert gate.request("a", 13, 10, 1, 1_500_000_002L) : "Floor change";
        assert !gate.request("a", Double.NaN, 10, 1, 1_500_000_003L);
        gate.remove("a");
        assert gate.request("a", 13, 10, 1, 1_500_000_003L) : "Recreated NPC has no stale cooldown";
        assert gate.request("a", 13, 10, 1, 0) : "Clock reset must recover";
        assert gate.requestWaypoint("w", 10, 10, 1, 0, 0, 0);
        assert !gate.requestWaypoint("w", 10.1, 10.1, 1.1, 0, 0, 1)
                : "Leader drift and the same waypoint must not restart movement";
        assert gate.requestWaypoint("w", 10.1, 10.1, 2, 0, 0, 2)
                : "A reached waypoint must advance even while the final goal drifts";
        gate.removeWaypoint("w");
        assert gate.requestWaypoint("w", 10, 10, 2, 0, 0, 3);
        System.out.println("Path request tests passed: independent NPCs, drift, expiry, floor, invalid and cleanup.");
    }
}
