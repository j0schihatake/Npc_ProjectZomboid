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
        System.out.println("A-Life materialization plan tests passed: strategic route retained.");
    }
}
