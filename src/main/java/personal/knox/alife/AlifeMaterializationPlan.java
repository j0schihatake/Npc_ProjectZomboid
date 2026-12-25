package personal.knox.alife;

import personal.knox.npc.own.OwnNpcOrder;
import java.util.ArrayList;
import java.util.List;

/**
 * The small, deterministic contract between a strategic A-Life squad and its
 * rendered representative.  Keeping it independent of the game adapter makes
 * promotion cheap and prevents a newly visible squad from falling back to a
 * random local patrol.
 */
public final class AlifeMaterializationPlan {
    private static final double ARRIVAL_RADIUS = 1.25;

    public record Plan(OwnNpcOrder order, double targetX, double targetY, String status) { }
    public record Member(String id, double x, double y, boolean leader) { }
    /** Runtime order for one visible member; followers never duplicate the strategic route. */
    public record MemberDirective(OwnNpcOrder order, String leaderId) { }

    private AlifeMaterializationPlan() { }

    public static Plan forSquad(Squad squad) {
        if (squad == null) throw new IllegalArgumentException("Missing squad");
        boolean arrived = squad.distanceTo(squad.targetX(), squad.targetY()) <= ARRIVAL_RADIUS;
        if (arrived) {
            return new Plan(OwnNpcOrder.GUARD, squad.targetX(), squad.targetY(), "holding");
        }
        return new Plan(OwnNpcOrder.GUARD, squad.targetX(), squad.targetY(), "en_route");
    }

    /** Stable nearby bodies for the visible slice of one strategic squad. */
    public static List<Member> members(Squad squad, int limit) {
        if (squad == null || limit < 0) throw new IllegalArgumentException("Invalid materialization request");
        int count = Math.min(Math.min(squad.members(), limit), Squad.MAX_MEMBERS);
        var result = new ArrayList<Member>(count);
        for (int index = 0; index < count; index++) {
            if (index == 0) {
                result.add(new Member("alife-" + squad.id(), squad.x(), squad.y(), true));
                continue;
            }
            double angle = Math.PI * 2.0 * (index - 1) / Math.max(1, count - 1);
            double radius = 0.75 + 0.12 * (index % 3);
            result.add(new Member("alife-" + squad.id() + "#" + (index + 1),
                    squad.x() + Math.cos(angle) * radius, squad.y() + Math.sin(angle) * radius, false));
        }
        return List.copyOf(result);
    }

    /**
     * The leader owns the strategic plan.  Every other visible member follows
     * that single body via OwnNpcLayer's common Java navigation contract.
     */
    public static MemberDirective directive(Squad squad, Member member, Plan plan) {
        if (squad == null || member == null || plan == null) throw new IllegalArgumentException("Missing materialization data");
        String leaderId = "alife-" + squad.id();
        return member.leader()
                ? new MemberDirective(plan.order(), "")
                : new MemberDirective(OwnNpcOrder.FOLLOW, leaderId);
    }
}
