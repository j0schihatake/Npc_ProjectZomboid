package personal.knox.npc.own;

import personal.knox.npc.NpcState;

public final class OwnNpcLayerTest {
    public static void run() {
        var spawnLayer=new OwnNpcLayer();
        String first=spawnLayer.debugSpawn(10.5,20.5,2).agentId();
        String second=spawnLayer.debugSpawn(11.5,20.5,2).agentId();
        assert spawnLayer.agent(first).x()==10.5 && spawnLayer.agent(first).z()==2;
        spawnLayer.remove(first);
        String replacement=spawnLayer.debugSpawn(12.5,20.5,2).agentId();
        spawnLayer.profession(first, "DOCTOR,FARMER");
        assert "DOCTOR".equals(spawnLayer.profession(first)) : "Primary profession must be first";
        assert "DOCTOR,FARMER".equals(spawnLayer.professions(first)) : "Multi-professions must be kept";
        assert spawnLayer.hasProfession(first, "FARMER") : "Combined profession must be actionable";
        assert !replacement.equals(second) && spawnLayer.count()==2 : "Deleting a body must not cause duplicate IDs";

        var layer = new OwnNpcLayer();
        var state = new NpcState(100, 0.1, 0.1, 0.1, 0.8, false, false,
                NpcState.Role.SCAVENGER, NpcState.Task.FOLLOW);
        var agent = new OwnNpcAgent("n1", "own", 0, 0, 0, 10, 0, 2, state);
        assert layer.spawn(agent).type() == OwnNpcEvent.Type.SPAWNED;
        assert layer.count() == 1;
        assert layer.syncBodyPosition("n1", 2.25, 3.5, 0);
        assert layer.agent("n1").x() == 2.25 && layer.agent("n1").y() == 3.5
                && layer.agent("n1").targetX() == 10
                : "Engine body position must update the simulation without losing the order";
        assert !layer.syncBodyPosition("missing", 2, 3, 0)
                : "Removed bodies cannot be resurrected by a late render pulse";
        layer.order("n1", OwnNpcOrder.FOLLOW, 10, 0);
        layer.followTarget(10, 0);
        var events = layer.tick(1, 8);
        assert !events.isEmpty();
        assert layer.agent("n1").x() > 0 : "Agent moved toward target";
        assert layer.agent("n1").state().hunger() > state.hunger() : "Needs decayed";
        layer.order("n1", OwnNpcOrder.FOLLOW, 50, 0);
        layer.followTarget(60, 60);
        layer.tick(1, 8);
        assert Math.hypot(layer.agent("n1").targetX() - 60, layer.agent("n1").targetY() - 60) < 4
                : "FOLLOW returns to the leader proximity band";
        assert layer.agent("n1").x() > 0 : "FOLLOW moves toward follow target";

        layer.order("n1", 50, 0);
        assert layer.agent("n1").targetX() == 50;
        var formation = new OwnNpcLayer();
        var formationIds = new String[4];
        for (int i = 0; i < formationIds.length; i++) {
            formationIds[i] = formation.debugSpawn(i, 0, 0).agentId();
            formation.order(formationIds[i], OwnNpcOrder.FOLLOW, 20, 20);
        }
        formation.followTarget(20, 20);
        formation.tick(0.01, 32);
        var targets = new java.util.HashSet<String>();
        for (var id : formationIds) {
            targets.add(Math.round(formation.agent(id).targetX()) + "," + Math.round(formation.agent(id).targetY()));
        }
        assert targets.size() > 1 : "Follow targets must form a spread, not one pile";
        formation.tick(0.01, 32);
        formation.tick(0.01, 32);
        formation.tick(0.01, 32);
        double maxMoved = 0;
        for (var id : formationIds) {
            var a = formation.agent(id);
            maxMoved = Math.max(maxMoved, Math.hypot(a.x() - 0, a.y() - 0));
        }
        assert maxMoved > 2 : "Follow formation must actually move agents over ticks";
        var close = new OwnNpcLayer();
        var closeIds = new String[2];
        for (int i = 0; i < closeIds.length; i++) {
            closeIds[i] = close.debugSpawn(10 + i, 10, 0).agentId();
            close.order(closeIds[i], OwnNpcOrder.FOLLOW, 10, 10);
        }
        close.followTarget(10, 10);
        close.tick(0.01, 32);
        assert Math.hypot(close.agent(closeIds[0]).targetX() - 10,
                close.agent(closeIds[0]).targetY() - 10) > 0.5
                : "A close follower must still move to its formation slot";
        var restoredFollowers = new OwnNpcLayer();
        var savedFollower = restoredFollowers.debugSpawn(1, 1, 0).agentId();
        restoredFollowers.restore(OwnNpcCodec.decode(OwnNpcCodec.encode(restoredFollowers.agents())));
        restoredFollowers.followTarget(40, 50, 0);
        assert restoredFollowers.refreshStartingCompanionTargets() == 1
                && restoredFollowers.orderOf(savedFollower) == OwnNpcOrder.FOLLOW
                && Math.hypot(restoredFollowers.agent(savedFollower).targetX() - 40,
                        restoredFollowers.agent(savedFollower).targetY() - 50) > 1
                : "Saved starting followers restore FOLLOW and receive the current player target";
        restoredFollowers.setFollowSpacing("CLOSE");
        restoredFollowers.refreshStartingCompanionTargets();
        double closeRadius = Math.hypot(restoredFollowers.agent(savedFollower).targetX() - 40,
                restoredFollowers.agent(savedFollower).targetY() - 50);
        restoredFollowers.setFollowSpacing("FAR");
        restoredFollowers.refreshStartingCompanionTargets();
        assert Math.hypot(restoredFollowers.agent(savedFollower).targetX() - 40,
                restoredFollowers.agent(savedFollower).targetY() - 50) > closeRadius + 0.8
                : "Follow spacing profiles keep independent close and far comfort distances";
        var healer = new OwnNpcAgent("n4", "own", 0, 0, 0, 0, 0, 2,
                new NpcState(50, 0.1, 0.1, 0.1, 0.5, false, false, NpcState.Role.GUARD, NpcState.Task.GUARD));
        layer.spawn(healer);
        layer.tick(1, 8);
        assert layer.agent("n4").state().health() > 50 : "Health regenerates";
        layer.remove("n4");
        var bleeder = new OwnNpcAgent("n3", "own", 0, 0, 0, 0, 0, 1,
                new NpcState(60, 0.1, 0.1, 0.1, 0.5, true, false,
                        NpcState.Role.GUARD, NpcState.Task.GUARD));
        layer.spawn(bleeder);
        layer.tick(0.01, 8);
        assert !layer.agent("n3").state().bleeding() : "Bleeding treated";
        layer.remove("n3");
        assert layer.damage("n1", 10).type() == OwnNpcEvent.Type.NEEDS;
        assert layer.damage("n1", 200).type() == OwnNpcEvent.Type.DIED;
        assert layer.agent("n1") == null;
        layer.restore(OwnNpcCodec.decode(OwnNpcCodec.encode(java.util.List.of(agent))));
        var hungryState = new NpcState(100, 0.9, 0.9, 0.1, 0.8, false, false,
                NpcState.Role.SCAVENGER, NpcState.Task.FOLLOW);
        var hungry = new OwnNpcAgent("n2", "own", 0, 0, 0, 0, 0, 2, hungryState);
        layer.spawn(hungry);
        layer.tick(0.01, 8);
        assert layer.agent("n2").state().hunger() < 0.9 : "Hunger reduced by supplies";
        assert layer.agent("n2").supplies() < 2 : "Supplies consumed";
        layer.remove("n2");
        assert layer.remove("n1").type() == OwnNpcEvent.Type.REMOVED;
        assert layer.count() == 0;
        var saved = OwnNpcCodec.encode(java.util.List.of(agent));
        layer.restore(OwnNpcCodec.decode(saved));
        assert layer.count() == 1 && layer.agent("n1") != null;
        try { layer.spawn(agent); layer.spawn(agent); throw new AssertionError("Duplicate accepted"); }
        catch (IllegalArgumentException expected) { }
        try { layer.remove("missing"); throw new AssertionError("Unknown removal accepted"); }
        catch (IllegalArgumentException expected) { }
        System.out.println("Own-NPC tests passed: spawn, bounded tick, movement, needs, removal and invalid input.");
    }
}
