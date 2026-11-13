package personal.knox.npc.own;

public final class OwnNpcPromotionTest {
    public static void run() {
        var population = new OwnNpcPopulation();
        population.add(new OwnNpcPopulation.Group("base", "own", OwnNpcPopulation.Group.Kind.BASE, 200, 0, 0, 0, 0));
        var layer = new OwnNpcLayer();
        assert OwnNpcPromotion.promote(population, layer, "base", 100) == OwnNpcLayer.MAX_NPCS;
        assert layer.count() == OwnNpcLayer.MAX_NPCS;
        assert OwnNpcPromotion.promote(population, layer, "base", 10) == 0 : "Active limit holds";
        assert OwnNpcPromotion.demote(population, layer, "base", 10) == OwnNpcLayer.MAX_NPCS - 10;
        assert layer.count() == 10;
        assert population.group("base").members() == 200 : "Strategic population unchanged";
        assert OwnNpcPromotion.demote(population, layer, "base", 0) == 10;
        assert layer.count() == 0;
        try { OwnNpcPromotion.promote(population, layer, "missing", 1); throw new AssertionError("Unknown group accepted"); }
        catch (IllegalArgumentException expected) { }
        population.add(new OwnNpcPopulation.Group("own-faction-scouts", "allies",
                OwnNpcPopulation.Group.Kind.FACTION_SQUAD, 3, 20, 20, 0, 2));
        var squadLayer = new OwnNpcLayer();
        squadLayer.groupMission("own-faction-scouts", 30, 31, 0);
        assert OwnNpcPromotion.promote(population, squadLayer, "own-faction-scouts", 3) == 3;
        assert squadLayer.orderOf("own-faction-scouts#1") == OwnNpcOrder.GUARD;
        assert squadLayer.orderOf("own-faction-scouts#2") == OwnNpcOrder.FOLLOW
                && "own-faction-scouts#1".equals(squadLayer.followLeaderOf("own-faction-scouts#2"))
                && "own-faction-scouts#1".equals(squadLayer.followLeaderOf("own-faction-scouts#3"))
                : "A-Life squad members follow their leader without formation slots";
        System.out.println("Own-NPC promotion tests passed: 200 strategic -> 64 active, cap and unknown group.");
    }
}
