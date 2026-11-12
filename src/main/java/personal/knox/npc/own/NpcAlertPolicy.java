package personal.knox.npc.own;

/** Individual alert propagation; no engine objects or global squad state. */
public final class NpcAlertPolicy {
    private NpcAlertPolicy() { }

    public static boolean hears(double distance, double radius) {
        if (!Double.isFinite(distance + radius) || distance < 0 || radius < 0)
            throw new IllegalArgumentException("Invalid alert distance");
        return distance <= radius;
    }

    /** Mod Options chatter choices: off, rare, normal, often. */
    public static long speechCooldownMillis(int frequency) {
        return switch (frequency) {
            case 0 -> Long.MAX_VALUE;
            case 1 -> 60_000L;
            case 2 -> 25_000L;
            default -> 10_000L;
        };
    }
}
