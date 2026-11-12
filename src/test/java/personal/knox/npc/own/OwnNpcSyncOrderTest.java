package personal.knox.npc.own;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** Threatened agents must be processed before the round-robin budget can skip them. */
public final class OwnNpcSyncOrderTest {
    public static void run() {
        var ids = List.of("a", "b", "c", "d");
        var alert = new java.util.HashMap<String, Long>(Map.of("c", 50L));
        var order = OwnNpcBodyAdapter.threatFirstOrder(ids, alert, Set.of("d"), 10, 1);
        assert order.get(0).equals("c") && order.get(1).equals("d")
                : "Alerted and aiming agents must be ordered first";
        assert order.size() == 4 : "Order must keep every agent exactly once";
        assert order.get(2).equals("b") && order.get(3).equals("a")
                : "Non-threatened agents keep round-robin order from cursor";
        var expired = new java.util.HashMap<String, Long>(Map.of("a", 5L));
        var plain = OwnNpcBodyAdapter.threatFirstOrder(ids, expired, Set.of(), 10, 0);
        assert plain.equals(ids) : "Expired alerts do not prioritize";
        var empty = OwnNpcBodyAdapter.threatFirstOrder(List.of(), Map.of(), Set.of(), 10, 0);
        assert empty.isEmpty() : "Empty layer yields empty order";
        System.out.println("Sync order: threatened agents first, round-robin kept.");
    }
}
