package personal.knox.npc.own;

import java.util.List;

/** Keeps directly created starting companions distinct from strategic squad proxies. */
public final class OwnNpcRuntimePolicy {
    private OwnNpcRuntimePolicy() { }

    public static boolean hasStartingCompanions(List<OwnNpcAgent> agents) {
        if (agents == null) throw new IllegalArgumentException("Missing agents");
        for (var agent : agents) {
            if (isStartingCompanion(agent)) return true;
        }
        return false;
    }

    /** Direct player party, distinct from materialised A-Life squad members. */
    public static boolean isStartingCompanion(OwnNpcAgent agent) {
        return agent != null && agent.id().startsWith("debug#");
    }
}
