package personal.knox.alife;

import personal.knox.npc.own.OwnNpcOrder;

public final class AlifeMaterializationPlanTest {
    private AlifeMaterializationPlanTest() { }

    public static void run() {
        var travelling = new Squad("route", "patrol", 3, 100, 4, Squad.Task.TRAVEL,
                10, 12, 0, 30, 40);
        var moving = AlifeMaterializationPlan.forSquad(travelling);
        assert moving.order() == OwnNpcOrder.GUARD;
        assert moving.status().equals("en_route");
        assert moving.targetX() == 30 && moving.targetY() == 40;

        var arrived = travelling.moved(30, 40, 0);
        var holding = AlifeMaterializationPlan.forSquad(arrived);
        assert holding.order() == OwnNpcOrder.GUARD;
        assert holding.status().equals("holding");
        assert holding.targetX() == 30 && holding.targetY() == 40;
        var members = AlifeMaterializationPlan.members(travelling, 2);
        assert members.size() == 2 && members.get(0).id().equals("alife-route") && members.get(0).leader();
        assert members.get(1).id().equals("alife-route#2") && !members.get(1).leader();
        assert AlifeMaterializationPlan.directive(travelling, members.get(0), moving).order() == OwnNpcOrder.GUARD
                && AlifeMaterializationPlan.directive(travelling, members.get(0), moving).leaderId().isEmpty()
                : "Only the A-Life leader owns the strategic route";
        assert AlifeMaterializationPlan.directive(travelling, members.get(1), moving).order() == OwnNpcOrder.FOLLOW
                && AlifeMaterializationPlan.directive(travelling, members.get(1), moving).leaderId().equals("alife-route")
                : "Visible A-Life members follow their leader through the shared controller";
        assert AlifeMaterializationPlan.members(travelling, 0).isEmpty();
        System.out.println("A-Life materialization plan tests passed: strategic route retained.");
    }
}
