package personal.knox.npc.own;

/**
 * Ported Project A-Life companion rules (ALifeCompanionRules.lua), adapted to
 * the PersonalKnox own-NPC model.  Game-object-free decision core; the Java
 * body adapter and Lua bridge feed positions and execute movement.
 *
 * Presets: balanced, careful, aggressive, quiet (Rules.PRESETS).
 * Orders: follow/follow_close/follow_loose, hold/hold_there, wait, come,
 * go_to, regroup, cover_me, watch_there, take_cover, retreat, melee_only,
 * guns_needed/guns_free/guns_people/guns_infected, hold_fire/fire_free,
 * attack_target, stealth_on/off, pickup_on/use/off, light_on/off, eat_now,
 * heal_self/heal_me, stack_door, stack_clear, clear_building, breach,
 * dismiss, ride_in, ride_out.
 */
public final class OwnNpcSquadPolicy {

    public static final long ORDER_GAP_MS = 250;
    public static final double ARRIVE_TILES = 2.5;
    public static final long COVER_RELEASE_MS = 12_000;

    private OwnNpcSquadPolicy() { }

    // ------------------------------------------------------------------ orders

    public static boolean orderKnown(String order) {
        return Orders.isMove(order) || Orders.isPoint(order) || Orders.isMode(order);
    }

    public static OwnNpcOrder orderOf(String order) {
        switch (order) {
            case "follow": case "follow_close": case "follow_loose":
            case "regroup": case "come": case "retreat": case "ride_in": case "ride_out":
                return OwnNpcOrder.FOLLOW;
            case "hold": case "hold_there": case "watch_there": case "stack_door":
            case "go_to": case "dismiss":
                return OwnNpcOrder.HOLD;
            case "guard": case "cover_me": case "attack_target": case "take_cover":
                return OwnNpcOrder.GUARD;
            case "pickup_on": case "pickup_use": case "loot":
                return OwnNpcOrder.LOOT;
            case "rest": case "eat_now": case "heal_self":
                return OwnNpcOrder.REST;
            default:
                if (orderKnown(order)) return OwnNpcOrder.FOLLOW; // mode orders keep the current stance
                throw new IllegalArgumentException("Unknown order: " + order);
        }
    }

    // ---------------------------------------------------------------- presets

    public static final class Preset {
        private final String name;
        private final String move;
        private final double spacing;
        private final String weapons;
        private final String fire;
        private final boolean stealth;
        private final String pickup;
        private final double crowd;
        private final double lowHp;
        private final double zombieReach;
        private final double guardReach;

        Preset(String name, String move, double spacing, String weapons, String fire,
               boolean stealth, String pickup, double crowd, double lowHp,
               double zombieReach, double guardReach) {
            this.name = name; this.move = move; this.spacing = spacing;
            this.weapons = weapons; this.fire = fire; this.stealth = stealth;
            this.pickup = pickup; this.crowd = crowd; this.lowHp = lowHp;
            this.zombieReach = zombieReach; this.guardReach = guardReach;
        }

        public String name() { return name; }
        public String move() { return move; }
        public double spacing() { return spacing; }
        public String weapons() { return weapons; }
        public String fire() { return fire; }
        public boolean stealth() { return stealth; }
        public String pickup() { return pickup; }
        public double crowd() { return crowd; }
        public double lowHp() { return lowHp; }
        public double zombieReach() { return zombieReach; }
        public double guardReach() { return guardReach; }
    }

    private static final Preset BALANCED = new Preset("balanced", "follow", 3, "needed", "free", false, "use", 2, 0.3, 2.5, 8);
    private static final Preset CAREFUL  = new Preset("careful",  "follow", 1.8, "needed", "hold", true, "use", 2, 0.5, 2.0, 6);
    private static final Preset AGGRESSIVE = new Preset("aggressive", "follow", 4, "free", "free", false, "on", 3, 0.2, 3.0, 10);
    private static final Preset QUIET = new Preset("quiet", "follow", 2, "melee", "hold", true, "off", 2, 0.5, 2.0, 6);

    public static Preset preset(String name) {
        if (name == null) return BALANCED;
        switch (name) {
            case "careful": return CAREFUL;
            case "aggressive": return AGGRESSIVE;
            case "quiet": return QUIET;
            default: return BALANCED;
        }
    }

    // ------------------------------------------------------------------ state

    public static final class State {
        private String presetName;
        private String move;
        private double spacing;
        private String weapons;
        private String fire;
        private boolean stealth;
        private String pickup;
        private double anchorX;
        private double anchorY;
        private double targetX;
        private double targetY;
        private long lastOrderMs = Long.MIN_VALUE;
        private long orderSinceMs;
        private String lastOrder = "";

        private State(String presetName) {
            Preset p = preset(presetName);
            this.presetName = p.name(); this.move = p.move(); this.spacing = p.spacing();
            this.weapons = p.weapons(); this.fire = p.fire(); this.stealth = p.stealth();
            this.pickup = p.pickup();
            this.anchorX = 0; this.anchorY = 0; this.targetX = 0; this.targetY = 0;
        }

        public static State fresh(String presetName) { return new State(presetName); }

        public String presetName() { return presetName; }
        public String move() { return move; }
        public double spacing() { return spacing; }
        public String weapons() { return weapons; }
        public String fire() { return fire; }
        public boolean stealth() { return stealth; }
        public String pickup() { return pickup; }
        public double anchorX() { return anchorX; }
        public double anchorY() { return anchorY; }
        public double targetX() { return targetX; }
        public double targetY() { return targetY; }
        public long lastOrderMs() { return lastOrderMs; }
        public long orderSinceMs() { return orderSinceMs; }
        public String lastOrder() { return lastOrder; }
    }

    public static boolean applyPreset(State state, String name) {
        Preset p = preset(name);
        state.presetName = p.name();
        state.weapons = p.weapons();
        state.fire = p.fire();
        state.stealth = p.stealth();
        state.pickup = p.pickup();
        // Spacing is NOT rewritten: a non-follow stance keeps its current spacing
        // (the A-Life rules only change spacing through follow_* orders).
        return true;
    }

    // ----------------------------------------------------------- order dispatch

    public static boolean applyOrder(State state, String order, double x, double y, double z, long nowMs) {
        if (!orderKnown(order)) return false;
        if (state.lastOrderMs != Long.MIN_VALUE && nowMs - state.lastOrderMs < ORDER_GAP_MS) return false;
        if (Orders.isPoint(order) && (Double.isNaN(x) || Double.isNaN(y))) {
            throw new IllegalArgumentException("Point order " + order + " requires a point");
        }
        Preset p = preset(state.presetName);
        switch (order) {
            case "follow": case "regroup": case "come": case "retreat":
                state.move = "follow"; clearAnchor(state); break;
            case "follow_close":
                state.move = "follow"; state.spacing = 1.6; clearAnchor(state); break;
            case "follow_loose":
                state.move = "follow"; state.spacing = p.spacing() + 1.5; clearAnchor(state); break;
            case "hold": case "hold_there": case "watch_there": case "stack_door": case "dismiss":
                state.move = "hold"; setAnchor(state, x, y); break;
            case "wait": case "go_to":
                state.move = "hold"; setAnchor(state, x, y); break;
            case "cover_me": case "guard": case "attack_target": case "take_cover":
                state.move = "guard"; setAnchor(state, x, y); break;
            case "melee_only": state.weapons = "melee"; break;
            case "guns_needed": state.weapons = "needed"; break;
            case "guns_free": state.weapons = "free"; break;
            case "guns_people": state.weapons = "people"; break;
            case "guns_infected": state.weapons = "infected"; break;
            case "hold_fire": state.fire = "hold"; break;
            case "fire_free": state.fire = "free"; break;
            case "stealth_on": state.stealth = true; break;
            case "stealth_off": state.stealth = false; break;
            case "pickup_on": state.pickup = "on"; break;
            case "pickup_use": state.pickup = "use"; break;
            case "pickup_off": state.pickup = "off"; break;
            default:
                // eat_now, heal_self, heal_me, stack_clear, clear_building, breach,
                // light_on/off, ride_in, ride_out: behavioral flags handled by the adapter.
                break;
        }
        state.lastOrderMs = nowMs;
        state.orderSinceMs = nowMs;
        state.lastOrder = order;
        return true;
    }

    private static void clearAnchor(State s) { s.anchorX = 0; s.anchorY = 0; s.targetX = 0; s.targetY = 0; }
    private static void setAnchor(State s, double x, double y) { s.anchorX = x; s.anchorY = y; s.targetX = x; s.targetY = y; }

    // --------------------------------------------------------------- geometry

    /**
     * Rules.followSlot: behind the leader (facing 0 points along +x), with a
     * 1.6-tile side spread per follower slot and a slight distance bump so a
     * lone follower never stands inside melee reach of its leader.
     */
    public static double[] followSlot(double px, double py, double facing, int index, int count, double spacing) {
        double spread = (index - (count - 1) / 2.0) * 1.6;
        double dist = spacing * 0.9 + 0.3;
        double cx = px - Math.cos(facing) * dist;
        double cy = py - Math.sin(facing) * dist;
        return new double[] {
                cx - Math.sin(facing) * spread,
                cy + Math.cos(facing) * spread };
    }

    /** Rules.catchUp: "place", "run", "walk" or "stay". */
    public static String catchUp(double dist, boolean seenByPlayer, boolean onScreen, double teleportTiles) {
        if (dist >= teleportTiles && !seenByPlayer && !onScreen) return "place";
        if (dist >= 6) return "run";
        if (dist >= 2.5) return "walk";
        return "stay";
    }

    /** Rules.onceDone: point orders release on arrival; take_cover after a calm gap. */
    public static boolean onceDone(State state, double distance, boolean calm, long nowMs) {
        if ("take_cover".equals(state.lastOrder)) {
            return calm && nowMs - state.orderSinceMs > COVER_RELEASE_MS;
        }
        return distance <= ARRIVE_TILES;
    }

    // ----------------------------------------------------------------- combat

    /** Rules.engageZombie, per-order reach rules. */
    public static boolean engageZombie(State state, double distSelf, double distPlayer,
                                       int crowd, double hpFraction, boolean pinned) {
        Preset p = preset(state.presetName);
        String move = state.move;
        if (pinned && distSelf <= Math.min(p.zombieReach(), 1.6)) return true;
        if (hpFraction <= p.lowHp()) return distSelf <= 1.2;           // arm's length when low
        if ("hold".equals(move)) return distSelf <= p.guardReach();     // hold: defend the ground
        if ("guard".equals(move)) return distSelf <= p.guardReach() || distSelf <= p.zombieReach();
        if ("wait".equals(move)) return distSelf <= p.zombieReach();
        if ("retreat".equals(move)) return distSelf <= 1.2;            // disengage at arm's length
        if (crowd >= 2) return distSelf <= Math.min(p.zombieReach(), 1.6) || distPlayer <= 1.4;
        return distSelf <= p.zombieReach();
    }

    /** Rules.gunAllowed: fire discipline × weapons mode. */
    public static boolean gunAllowed(State state, boolean targetIsHuman, int crowd, double hpFraction) {
        if ("hold".equals(state.fire)) return false;
        if (state.stealth && !targetIsHuman) return false;
        Preset p = preset(state.presetName);
        switch (state.weapons) {
            case "melee": return false;
            case "free": return true;
            case "people": return targetIsHuman;
            case "infected": return !targetIsHuman;
            case "needed":
            default:
                if (targetIsHuman) return true;
                return crowd >= p.crowd() || hpFraction <= p.lowHp();
        }
    }

    // ------------------------------------------------------------ order tables

    private static final class Orders {
        static final String[] MOVE = { "follow", "follow_close", "follow_loose", "hold",
                "hold_there", "wait", "come", "go_to", "regroup", "cover_me", "watch_there",
                "take_cover", "retreat", "attack_target", "guard", "dismiss", "ride_in", "ride_out" };
        static final String[] POINT = { "hold_there", "watch_there", "go_to", "stack_door",
                "come", "regroup", "take_cover", "attack_target", "breach", "clear_building" };
        static final String[] MODE = { "melee_only", "guns_needed", "guns_free", "guns_people",
                "guns_infected", "hold_fire", "fire_free", "stealth_on", "stealth_off",
                "pickup_on", "pickup_use", "pickup_off", "light_on", "light_off", "eat_now",
                "heal_self", "heal_me", "stack_clear", "clear_building", "breach" };

        static boolean in(String[] t, String o) {
            for (String s : t) if (s.equals(o)) return true;
            return false;
        }
        static boolean isMove(String o) { return in(MOVE, o); }
        static boolean isPoint(String o) { return in(POINT, o); }
        static boolean isMode(String o) { return in(MODE, o); }
    }
}
