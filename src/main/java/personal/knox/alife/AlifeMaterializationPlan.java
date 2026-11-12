package personal.knox.alife;

import personal.knox.npc.own.OwnNpcOrder;

/**
 * The small, deterministic contract between a strategic A-Life squad and its
 * rendered representative.  Keeping it independent of the game adapter makes
 * promotion cheap and prevents a newly visible squad from falling back to a
 * random local patrol.
 */
public final class AlifeMaterializationPlan {
    private static final double ARRIVAL_RADIUS = 1.25;

    public record Plan(OwnNpcOrder order, double targetX, double targetY, String status) { }

    private AlifeMaterializationPlan() { }

    public static Plan forSquad(Squad squad) {
        if (squad == null) throw new IllegalArgumentException("Missing squad");
        boolean arrived = squad.distanceTo(squad.targetX(), squad.targetY()) <= ARRIVAL_RADIUS;
        if (arrived) {
            return new Plan(OwnNpcOrder.GUARD, squad.targetX(), squad.targetY(), "holding");
        }
        return new Plan(OwnNpcOrder.GUARD, squad.targetX(), squad.targetY(), "en_route");
    }
}
