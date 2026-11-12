package personal.knox.npc.own;

public final class OwnNpcTargetZCodecTest {
    public static void run() {
        var layer = new OwnNpcLayer();
        String follower = layer.debugSpawn(10, 10, 2).agentId();
        layer.order(follower, OwnNpcOrder.FOLLOW, 10, 10);
        layer.followTarget(10, 10, 0);
        assert layer.targetZ(follower) == 0 : "FOLLOW descends with the leader";
        layer.followTarget(10, 10, 3);
        assert layer.targetZ(follower) == 3 : "FOLLOW climbs with the leader";
        layer.order(follower, OwnNpcOrder.GUARD, 10, 10);
        assert layer.targetZ(follower) == 2 : "GUARD keeps its own floor";
        layer.order(follower, OwnNpcOrder.HOLD, 10, 10);
        assert layer.targetZ(follower) == 2 : "HOLD does not chase the leader's floor";
        var values = new java.util.LinkedHashMap<String, Double>();
        values.put("n1", 0.0);
        values.put("n2", 1.0);
        var back = OwnNpcTargetZCodec.decode(OwnNpcTargetZCodec.encode(values));
        assert back.equals(values);
        try { OwnNpcTargetZCodec.decode("bad"); throw new AssertionError("Bad line accepted"); }
        catch (IllegalArgumentException expected) { }
        System.out.println("Own-NPC target-Z codec tests passed: round-trip and invalid line.");
    }
}
