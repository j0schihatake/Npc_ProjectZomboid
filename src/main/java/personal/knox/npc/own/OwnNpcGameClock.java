package personal.knox.npc.own;

/** Elapsed world hours, scoped to one player/world instance; excludes menu time. */
public final class OwnNpcGameClock {
    private Object world;
    private double previous = Double.NaN;

    public double elapsed(Object world, double hours) {
        if (world == null || !Double.isFinite(hours) || hours < 0) return 0;
        if (this.world != world || !Double.isFinite(previous)) {
            this.world = world;
            previous = hours;
            return 0;
        }
        double elapsed = Math.max(0, hours - previous);
        previous = hours;
        return elapsed;
    }
}
