package personal.knox.npc.own;

import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import personal.knox.npc.NpcNeeds;

/** Explicit, bounded, game-agnostic own NPC manager. */
public final class OwnNpcLayer {
    public static final int MAX_NPCS = 64;
    public static final double STEP_METERS = 2.0;
    private final Map<String, OwnNpcAgent> agents = new LinkedHashMap<>();
    // A materialised B42 body owns its physical coordinates.  The slow
    // strategic tick still maintains needs/orders, but must not advance a
    // second phantom position that fights engine pathfinding.
    private final java.util.Set<String> engineDriven = new java.util.HashSet<>();
    private final Map<String, OwnNpcOrder> orders = new LinkedHashMap<>();
    private final Map<String, Double> targetZ = new LinkedHashMap<>();
    private final List<String> schedule = new ArrayList<>();
    private final Map<String, Double> lastNeedClock = new LinkedHashMap<>();
    private final ArrayDeque<OwnNpcEvent> pendingEvents = new ArrayDeque<>();
    private final java.util.Set<String> followRetargetPending = new java.util.LinkedHashSet<>();
    /** Last leader point consumed by each materialised FOLLOW agent. */
    private final Map<String, FollowAnchor> followAnchors = new LinkedHashMap<>();
    private int cursor;
    private double needClock;
    private double followX, followY;
    // A personal follow point is a short-lived destination, not a new path
    // every render pulse.  Knox chooses a free local point and lets the NPC
    // reach it before replacing it; retain that stability in Java.
    private double lastStartingFollowX = Double.NaN, lastStartingFollowY = Double.NaN;
    private static final double FOLLOW_RETARGET_DISTANCE = 0.75;
    private double followSpacing = 2.8;
    private double needRate = 1;

    /**
     * Shared boundary between persistent NPC decisions and a materialised game
     * world.  Squad, A-Life and future jobs ask the same Java resolver for a
     * usable nearby destination; the layer itself stays free of game classes.
     */
    @FunctionalInterface
    public interface FollowPointResolver {
        double[] resolve(String id, double leaderX, double leaderY, double leaderZ,
                         double radius, List<OwnNpcAgent> agents);
    }

    private record FollowAnchor(double x, double y, double z) { }

    public void setNeedRate(double rate) {
        if (!Double.isFinite(rate) || rate < 0) throw new IllegalArgumentException("Invalid need rate");
        needRate = rate;
    }

    public int count() { return agents.size(); }
    public OwnNpcAgent agent(String id) { return agents.get(id); }
    public List<OwnNpcAgent> agents() { return List.copyOf(agents.values()); }

    /**
     * Reconciles the persistent simulation snapshot with the actual engine
     * body.  The renderer advances bodies between slow need/A-Life ticks; if
     * that position is not fed back, a follower keeps navigating from its old
     * spawn point and several companions can select the same destination.
     */
    public boolean syncBodyPosition(String id, double x, double y, double z) {
        if (!Double.isFinite(x + y + z)) return false;
        var agent = agents.get(id);
        if (agent == null) return false;
        if (Math.abs(agent.x() - x) < 0.001 && Math.abs(agent.y() - y) < 0.001
                && Math.abs(agent.z() - z) < 0.001) return true;
        agents.put(id, agent.moved(x, y, z));
        return true;
    }

    /** Switches coordinate authority between strategic and materialised simulation. */
    public void setEngineDriven(String id, boolean value) {
        if (id == null) return;
        if (value) engineDriven.add(id); else engineDriven.remove(id);
    }

    boolean engineDriven(String id) { return engineDriven.contains(id); }

    /** Catch up deferred need time for persistence only; normal body sync stays cheap. */
    public List<OwnNpcAgent> snapshotAgents() {
        return agents.values().stream().map(agent -> {
            double hours=needClock-lastNeedClock.get(agent.id());
            return hours==0 ? agent : agent.withState(NpcNeeds.tick(agent.state(),hours));
        }).toList();
    }

    public OwnNpcEvent spawn(OwnNpcAgent agent) {
        if (agent == null || agents.containsKey(agent.id()))
            throw new IllegalArgumentException("Duplicate or missing agent");
        if (agents.size() >= MAX_NPCS) throw new IllegalStateException("NPC budget exhausted");
        agents.put(agent.id(), agent);
        schedule.add(agent.id());
        lastNeedClock.put(agent.id(),needClock);
        return new OwnNpcEvent(OwnNpcEvent.Type.SPAWNED, agent.id(), agent.x(), agent.y(), agent.z(), "spawn");
    }

    public OwnNpcEvent debugSpawn(double x, double y, double z) {
        int index=1;
        while(agents.containsKey("debug#"+index)) index++;
        String id="debug#"+index;
        var state = new personal.knox.npc.NpcState(100, 0.2, 0.2, 0.2, 0.7,
                false, false, personal.knox.npc.NpcState.Role.SCAVENGER,
                personal.knox.npc.NpcState.Task.FOLLOW);
        var event=spawn(new OwnNpcAgent(id, "own", x, y, z, x + 3, y, 2, state));
        targetZ.put(id, z);
        return event;
    }

    public void restore(List<OwnNpcAgent> restored) {
        if (restored == null) throw new IllegalArgumentException("Missing agents");
        if (restored.size() > MAX_NPCS) throw new IllegalArgumentException("Too many agents");
        var validated=new LinkedHashMap<String,OwnNpcAgent>();
        for (var agent : restored) {
            if(agent==null || validated.putIfAbsent(agent.id(),agent)!=null)
                throw new IllegalArgumentException("Null or duplicate restored agent");
        }
        agents.clear();agents.putAll(validated);
        schedule.clear();schedule.addAll(validated.keySet());
        orders.clear();targetZ.clear();followLeaders.clear();followAnchors.clear();lastNeedClock.clear();pendingEvents.clear();engineDriven.clear();
        cursor=0;needClock=0;followX=0;followY=0;
        lastStartingFollowX = Double.NaN;
        lastStartingFollowY = Double.NaN;
        for(var agent : restored) {
            lastNeedClock.put(agent.id(),0.0);
            targetZ.put(agent.id(),agent.z());
        }
    }

    public OwnNpcEvent order(String id, OwnNpcOrder order, double tx, double ty) {
        if (order == null) throw new IllegalArgumentException("Missing order");
        followLeaders.remove(id);
        followAnchors.remove(id);
        var event = order(id, tx, ty);
        orders.put(id, order);
        var agent = agents.get(id);
        var task = switch (order) {
            case FOLLOW -> personal.knox.npc.NpcState.Task.FOLLOW;
            case HOLD -> personal.knox.npc.NpcState.Task.IDLE;
            case GUARD -> personal.knox.npc.NpcState.Task.GUARD;
            case LOOT -> personal.knox.npc.NpcState.Task.LOOT;
            case REST -> personal.knox.npc.NpcState.Task.REST;
        };
        agents.put(id, agent.withState(agent.state().withTask(task)));
        return event;
    }

    public void followTarget(double x, double y) {
        if (!Double.isFinite(x + y)) throw new IllegalArgumentException("Invalid follow target");
        followX = x;
        followY = y;
    }

    public void followTarget(double x, double y, double z) {
        if (!Double.isFinite(z)) throw new IllegalArgumentException("Invalid follow floor");
        followTarget(x, y);
        targetZ.put("__follow__", z);
    }

    /** Knox-style close/balanced/far companion comfort distance, applied without world regeneration. */
    public void setFollowSpacing(String profile) {
        String value = profile == null ? "BALANCED" : profile.trim().toUpperCase(java.util.Locale.ROOT);
        double next = switch (value) {
            case "CLOSE" -> 1.5;
            case "FAR" -> 4.5;
            default -> 2.8;
        };
        if (Math.abs(next - followSpacing) > 0.001) {
            followSpacing = next;
            // A changed user preference must be applied even when a companion
            // was already comfortable at the former distance.
            for (String id : schedule) if (orderOf(id) == OwnNpcOrder.FOLLOW) followRetargetPending.add(id);
        }
    }

    /**
     * Every companion follows the leader, rather than a named slot in a
     * formation.  Once close enough it keeps the place it naturally reached;
     * the game's collision system, doors and local combat then determine where
     * individuals stand.  This deliberately never sends a returned companion
     * back out to an artificial ring around the leader.
     */
    private OwnNpcAgent refreshLeaderFollowTarget(OwnNpcAgent agent) {
        return refreshLeaderFollowTarget(agent, null);
    }

    private OwnNpcAgent refreshLeaderFollowTarget(OwnNpcAgent agent, FollowPointResolver resolver) {
        followRetargetPending.remove(agent.id());
        var leader = agents.get(followLeaders.get(agent.id()));
        double leaderX = leader == null ? followX : leader.x();
        double leaderY = leader == null ? followY : leader.y();
        double radius = Math.min(3.0, Math.max(0.9, followSpacing * 0.72));
        double[] destination = resolver == null ? null
                : resolver.resolve(agent.id(), leaderX, leaderY, targetZ(agent.id()), radius, agents());
        if (destination == null || destination.length < 2
                || !Double.isFinite(destination[0] + destination[1])) {
            destination = individualFollowDestination(agent.id(), leaderX, leaderY);
        }
        // Do not treat the outer comfort radius as an arrival condition.
        // That made every companion halt on the same invisible circle and
        // overlap at doors.  Arrival belongs to each individual's selected
        // nearby point, just as Knox reserves a free square per follower.
        return agent.withTarget(destination[0], destination[1]);
    }

    /**
     * Java equivalent of Knox's nearby-free-square search.  There are no named
     * formation slots: a companion receives a deterministic, local preference
     * around the current leader, and an occupied preference simply advances to
     * the next candidate.  Stable preferences prevent target thrash every
     * 50-ms locomotion pulse; real square passability remains the renderer's
     * responsibility because this persistent layer has no game classes.
     */
    private double[] individualFollowDestination(String id, double leaderX, double leaderY) {
        final int candidates = 16;
        final double radius = Math.min(3.0, Math.max(0.9, followSpacing * 0.72));
        int start = Math.floorMod(id.hashCode(), candidates);
        for (int attempt = 0; attempt < candidates; attempt++) {
            int index = (start + attempt) % candidates;
            double angle = Math.PI * 2.0 * index / candidates;
            // A slight deterministic radial variation avoids a visual ring
            // while keeping every target within the selected follow profile.
            double variedRadius = radius * (0.82 + 0.06 * Math.floorMod(id.hashCode() >>> 4, 3));
            double x = leaderX + Math.cos(angle) * variedRadius;
            double y = leaderY + Math.sin(angle) * variedRadius;
            if (!followDestinationTaken(id, x, y)) return new double[]{x, y};
        }
        // Dense squads can exhaust the bounded candidate set.  Targeting the
        // leader is a safe last resort; collision and the next refresh will
        // spread bodies again instead of freezing a follower.
        return new double[]{leaderX, leaderY};
    }

    private boolean followDestinationTaken(String id, double x, double y) {
        for (var other : agents.values()) {
            if (other.id().equals(id) || orderOf(other.id()) != OwnNpcOrder.FOLLOW) continue;
            if (Math.hypot(other.targetX() - x, other.targetY() - y) < 0.70) return true;
        }
        return false;
    }

    /**
     * Refreshes formation destinations without advancing simulation time.
     * The render adapter calls this from its lightweight follow pulse; doing it
     * separately prevents a visible companion from waiting for the two-second
     * needs/A-Life runtime tick before reacting to player movement.
     */
    public int refreshFollowTargets() {
        return refreshFollowTargets(null);
    }

    /** Rejoin after a temporary combat retreat without replacing the player's FOLLOW order. */
    public boolean requestFollowRefresh(String id) {
        if (id == null || orderOf(id) != OwnNpcOrder.FOLLOW || !agents.containsKey(id)) return false;
        followRetargetPending.add(id);
        return true;
    }

    /**
     * Updates every FOLLOW relationship through one stable Java contract.
     * Direct player companions use {@link #followTarget}; an A-Life member
     * uses its registered materialised leader.  In both cases a sub-cell
     * leader movement preserves the current path and prevents animation/path
     * restarts every client pulse.
     */
    public int refreshFollowTargets(FollowPointResolver resolver) {
        int refreshed = 0;
        for (String id : schedule) {
            if (orderOf(id) != OwnNpcOrder.FOLLOW) continue;
            var agent = agents.get(id);
            if (agent == null) continue;
            var leader = agents.get(followLeaders.get(id));
            double leaderX = leader == null ? followX : leader.x();
            double leaderY = leader == null ? followY : leader.y();
            double leaderZ = leader == null ? targetZ("__follow__") : leader.z();
            var previous = followAnchors.get(id);
            boolean moved = previous == null
                    || Math.hypot(leaderX - previous.x(), leaderY - previous.y()) >= FOLLOW_RETARGET_DISTANCE
                    || Math.abs(leaderZ - previous.z()) > 0.4;
            if (!moved && !followRetargetPending.contains(id)) continue;
            agents.put(id, refreshLeaderFollowTarget(agent, resolver));
            followAnchors.put(id, new FollowAnchor(leaderX, leaderY, leaderZ));
            refreshed++;
        }
        return refreshed;
    }

    /**
     * Refreshes the directly spawned player party without depending on a
     * scheduler order restored from an older save.  The persistent agent state
     * already carries FOLLOW, while command orders are intentionally transient;
     * treating that state as authoritative here prevents a restored companion
     * from keeping its old spawn target forever.
     */
    public int refreshStartingCompanionTargets() {
        return refreshStartingCompanionTargets(null);
    }

    /** Applies a live-world free-square resolver without coupling the layer to B42 classes. */
    public int refreshStartingCompanionTargets(FollowPointResolver resolver) {
        var followers = new ArrayList<String>();
        for (var agent : agents.values()) {
            if (!agent.id().startsWith("debug#")) continue;
            if (orderOf(agent.id()) == OwnNpcOrder.FOLLOW
                    || agent.state().task() == personal.knox.npc.NpcState.Task.FOLLOW) {
                followers.add(agent.id());
                orders.put(agent.id(), OwnNpcOrder.FOLLOW);
            }
        }
        boolean preferenceChanged = followers.stream().anyMatch(followRetargetPending::contains);
        boolean leaderMoved = !Double.isFinite(lastStartingFollowX)
                || Math.hypot(followX - lastStartingFollowX, followY - lastStartingFollowY) >= FOLLOW_RETARGET_DISTANCE;
        if (!preferenceChanged && !leaderMoved) return 0;
        for (String id : followers) {
            var agent = agents.get(id);
            agents.put(id, refreshLeaderFollowTarget(agent, resolver));
        }
        lastStartingFollowX = followX;
        lastStartingFollowY = followY;
        return followers.size();
    }

    /** Makes an NPC accompany a materialised squad leader without using the player follow target. */
    public void followLeader(String id, String leaderId) {
        if (id == null || leaderId == null || id.equals(leaderId)
                || !agents.containsKey(id) || !agents.containsKey(leaderId))
            throw new IllegalArgumentException("Invalid squad leader relation");
        var leader = agents.get(leaderId);
        order(id, OwnNpcOrder.FOLLOW, leader.x(), leader.y());
        followLeaders.put(id, leaderId);
    }

    public String followLeaderOf(String id) { return followLeaders.getOrDefault(id, ""); }

    public java.util.Map<String, Double> targetZMap() { return new LinkedHashMap<>(targetZ); }

    public void restoreTargetZ(java.util.Map<String, Double> values) {
        if (values == null) throw new IllegalArgumentException("Missing target floors");
        targetZ.clear();
        targetZ.putAll(values);
    }

    public double targetZ(String id) {
        if (orderOf(id) == OwnNpcOrder.FOLLOW) {
            var leader = agents.get(followLeaders.get(id));
            if (leader != null) return leader.z();
        }
        if (orderOf(id) == OwnNpcOrder.FOLLOW && targetZ.containsKey("__follow__"))
            return targetZ.get("__follow__");
        return targetZ.getOrDefault(id, targetZ.getOrDefault("__follow__", 0.0));
    }


    public OwnNpcOrder orderOf(String id) { return orders.getOrDefault(id, OwnNpcOrder.HOLD); }

    public OwnNpcEvent order(String id, double tx, double ty) {
        var agent = agents.get(id);
        if (agent == null) throw new IllegalArgumentException("Unknown agent");
        if (!Double.isFinite(tx + ty)) throw new IllegalArgumentException("Invalid target");
        var updated = agent.withTarget(tx, ty);
        agents.put(id, updated);
        return new OwnNpcEvent(OwnNpcEvent.Type.MOVED, id, updated.x(), updated.y(), updated.z(), "order");
    }

    private double baseX, baseY, baseZ;
    private boolean hasBase;

    public synchronized String setBase(double x, double y, double z) {
        if (!Double.isFinite(x + y + z)) throw new IllegalArgumentException("Invalid base");
        baseX = x; baseY = y; baseZ = z; hasBase = true;
        return String.format(java.util.Locale.ROOT, "base=%.1f,%.1f,%.1f", x, y, z);
    }

    public synchronized String baseSummary() {
        if (!hasBase) return "base=none";
        return String.format(java.util.Locale.ROOT, "base=%.1f,%.1f,%.1f", baseX, baseY, baseZ);
    }

    public synchronized int guardBase() {
        if (!hasBase) throw new IllegalStateException("No base");
        int count = 0;
        for (var agent : agents.values()) {
            orders.put(agent.id(), OwnNpcOrder.GUARD);
            agents.put(agent.id(), agent.withTarget(baseX, baseY));
            count++;
        }
        return count;
    }

    public String needs(String id) {
        var agent = agent(id);
        if (agent == null) return "";
        return String.format(java.util.Locale.ROOT, "hunger=%.3f thirst=%.3f fatigue=%.3f",
                agent.state().hunger(), agent.state().thirst(), agent.state().fatigue());
    }

    public void relieve(String id, double hunger, double thirst) {
        var agent = agent(id);
        if (agent == null) return;
        var state = agent.state();
        agents.put(id, agent.withState(state.withNeeds(
                Math.max(0, state.hunger() - hunger), Math.max(0, state.thirst() - thirst), state.fatigue())));
    }

    public void debugSetNeeds(String id, double hunger, double thirst) {
        var agent = agent(id);
        if (agent == null) return;
        var state = agent.state();
        agents.put(id, agent.withState(state.withNeeds(
                Math.max(0, Math.min(1, hunger)), Math.max(0, Math.min(1, thirst)), state.fatigue())));
    }

    public void heal(String id, double amount) {
        var agent = agent(id);
        if (agent == null) return;
        var state = agent.state();
        agents.put(id, agent.withState(state.withHealth(Math.min(100, state.health() + amount)).withBleeding(false)));
    }

    private final java.util.Map<String, double[]> groupMissions = new java.util.HashMap<>();
    /** follower id -> live leader id; transient and rebuilt when groups are promoted. */
    private final java.util.Map<String, String> followLeaders = new java.util.HashMap<>();
    private final java.util.Map<String, String> professions = new java.util.HashMap<>();
    private final java.util.Map<String, java.util.LinkedHashSet<String>> professionSets = new java.util.HashMap<>();
    private int baseFood = 0;
    private int baseMeals = 0;
    private int baseWater = 0;
    private int baseMeds = 0;
    private int farmStage = 0;
    private int baseMaterials = 0;
    private int baseFuel = 0;
    private int baseAmmo = 0;
    private int baseLaundry = 0;
    private int morale = 50;
    private int alarm = 0;
    private int cleanClothes = 0;
    private int vehicleFuel = 0;
    private final personal.knox.npc.own.OwnBaseRules rules = new personal.knox.npc.own.OwnBaseRules();
    private final java.util.ArrayDeque<String> journal = new java.util.ArrayDeque<>();
    private final java.util.Map<String, Integer> facilities = new java.util.LinkedHashMap<>();
    private int wounded = 0;
    private boolean medicAssigned = false;
    private int guardShift = 1;
    private personal.knox.npc.own.OwnBaseBlueprint.State blueprint = null;

    public boolean consumeBaseFood() {
        if (baseMeals > 0) { baseMeals--; return true; }
        if (baseFood <= 0) return false;
        baseFood--;
        return true;
    }

    public String cook() {
        if (baseFood <= 0) return "no-food " + baseStock();
        baseFood--;
        baseMeals += 2;
        return baseStock();
    }

    public boolean consumeBaseWater() {
        if (baseWater <= 0) return false;
        baseWater--;
        return true;
    }

    public String baseSnapshot() {
        var out = new StringBuilder();
        out.append("food=").append(baseFood).append(";meals=").append(baseMeals)
                .append(";water=").append(baseWater).append(";meds=").append(baseMeds)
                .append(";materials=").append(baseMaterials).append(";fuel=").append(baseFuel)
                .append(";ammo=").append(baseAmmo).append(";laundry=").append(baseLaundry)
                .append(";morale=").append(morale).append(";alarm=").append(alarm)
                .append(";clean=").append(cleanClothes).append(";vehicleFuel=").append(vehicleFuel)
                .append(";farm=").append(farmStage).append(';');
        facilities.forEach((k, v) -> out.append("fac=").append(k).append(':').append(v).append(';'));
        if (blueprint != null) {
            out.append("bp=").append(blueprint.width()).append(',').append(blueprint.height())
                    .append(',').append(blueprint.done()).append(',').append(blueprint.work()).append(';');
        }
        for (var entry : professionSets.entrySet())
            out.append("prof=").append(entry.getKey()).append(':').append(String.join(",", entry.getValue())).append(';');
        return out.toString();
    }

    public void restoreBase(String text) {
        if (text == null || text.isBlank()) return;
        for (String row : text.split(";")) {
            int eq = row.indexOf('=');
            if (eq <= 0) continue;
            String key = row.substring(0, eq);
            String value = row.substring(eq + 1);
            try {
                switch (key) {
                    case "food" -> baseFood = Math.max(0, Integer.parseInt(value));
                    case "meals" -> baseMeals = Math.max(0, Integer.parseInt(value));
                    case "materials" -> baseMaterials = Math.max(0, Integer.parseInt(value));
                    case "fuel" -> baseFuel = Math.max(0, Integer.parseInt(value));
                    case "ammo" -> baseAmmo = Math.max(0, Integer.parseInt(value));
                    case "laundry" -> baseLaundry = Math.max(0, Integer.parseInt(value));
                    case "morale" -> morale = Math.max(0, Math.min(100, Integer.parseInt(value)));
                    case "alarm" -> alarm = Math.max(0, Math.min(3, Integer.parseInt(value)));
                    case "clean" -> cleanClothes = Math.max(0, Integer.parseInt(value));
                    case "vehicleFuel" -> vehicleFuel = Math.max(0, Integer.parseInt(value));
                    case "farm" -> farmStage = Math.max(0, Math.min(4, Integer.parseInt(value)));
                    case "fac" -> {
                        int colon = value.indexOf(':');
                        if (colon > 0) facilities.put(value.substring(0, colon), Math.max(0, Integer.parseInt(value.substring(colon + 1))));
                    }
                    case "bp" -> {
                        String[] p = value.split(",");
                        if (p.length == 4) blueprint = new personal.knox.npc.own.OwnBaseBlueprint.State(
                                Integer.parseInt(p[0]), Integer.parseInt(p[1]),
                                Integer.parseInt(p[2]), Integer.parseInt(p[3]));
                    }
                    case "water" -> baseWater = Math.max(0, Integer.parseInt(value));
                    case "meds" -> baseMeds = Math.max(0, Integer.parseInt(value));
                    case "prof" -> {
                        int colon = value.indexOf(':');
                        if (colon > 0) profession(value.substring(0, colon), value.substring(colon + 1));
                    }
                    default -> { }
                }
            } catch (NumberFormatException ignored) { }
        }
    }

    public String blueprintStart(int width, int height) {
        blueprint = personal.knox.npc.own.OwnBaseBlueprint.start(width, height);
        return blueprintState();
    }

    public String blueprintTick(int workers) {
        if (blueprint == null) return "no-blueprint";
        blueprint = personal.knox.npc.own.OwnBaseBlueprint.tick(blueprint, workers);
        return blueprintState();
    }

    public String blueprintState() {
        if (blueprint == null) return "no-blueprint";
        return "w=" + blueprint.width() + " h=" + blueprint.height()
                + " done=" + blueprint.done() + " work=" + blueprint.work()
                + (blueprint.complete() ? " complete=true" : "");
    }

    public int guardCount() {
        int guards = 0;
        for (var agent : agents())
            if (hasProfession(agent.id(), "GUARD")) guards++;
        return guards;
    }

    private boolean isGuard(String value) {
        return "GUARD".equals(value) || "PATROL".equals(value) || "ENFORCER".equals(value);
    }

    public String baseDefense() {
        int guards = guardCount();
        var plan = personal.knox.npc.own.OwnBaseDefense.plan(guards, 0, 1);
        return "guards=" + guards + " plan=" + plan;
    }

    public String rule(String key, int value) {
        try {
            int applied = rules.set(key, value);
            return key + "=" + applied;
        } catch (IllegalArgumentException error) { return "invalid-rule"; }
    }

    public String rules() { return rules.snapshot(); }
    public int ruleCount() { return 30; }

    public int alarm() { return alarm; }

    public String alarm(int level) {
        alarm = Math.max(0, Math.min(3, level));
        record("alarm=" + alarm);
        return "alarm=" + alarm;
    }

    public void record(String event) {
        if (event == null || event.isBlank()) return;
        journal.addLast(event.length() > 80 ? event.substring(0, 80) : event);
        while (journal.size() > 32) journal.removeFirst();
    }

    public String journalText() { return String.join("|", journal); }

    public static int[] guardShifts(int guards, int shifts) {
        int g = Math.max(0, guards), s = Math.max(1, Math.min(4, shifts));
        int[] out = new int[s];
        for (int i = 0; i < g; i++) out[i % s]++;
        return out;
    }

    public int constructionMaterials(int width, int height) {
        return Math.max(1, Math.min(32, width)) * Math.max(1, Math.min(32, height)) * 2;
    }

    public int purifyWater(int raw) {
        int clean = Math.max(0, raw) / 2;
        baseWater = Math.min(200, baseWater + clean);
        return clean;
    }

    public int fishYield(boolean rod) {
        int yield = rod ? rules.get("fishYield") : 1;
        baseFood = Math.min(rules.get("foodCap"), baseFood + yield);
        return yield;
    }

    public int huntYield(boolean rifle) {
        int yield = rifle ? rules.get("huntYield") : 2;
        baseFood = Math.min(rules.get("foodCap"), baseFood + yield);
        return yield;
    }

    public int storageCap(String type) {
        if (type == null) return 0;
        return switch (type.toUpperCase(java.util.Locale.ROOT)) {
            case "FOOD" -> rules.get("foodCap"); case "WATER" -> rules.get("waterCap");
            case "MEDS" -> rules.get("medsCap"); case "MATERIALS" -> rules.get("materialsCap");
            case "FUEL" -> rules.get("fuelCap"); case "AMMO" -> rules.get("ammoCap");
            default -> 0;
        };
    }

    public int generatorHours(int fuel) { return Math.max(0, fuel) * rules.get("generatorHoursPerFuel"); }

    public int vehicleFuelCost(int km) { return Math.max(0, km) / Math.max(1, rules.get("vehicleKmPerFuel")); }

    public String equipmentTemplate(String profession) {
        String value = profession == null ? "" : profession.toUpperCase(java.util.Locale.ROOT);
        return switch (value) {
            case "GUARD", "ENFORCER" -> "pistol,vest,helmet";
            case "HUNTER" -> "rifle,knife,backpack";
            case "FISHER" -> "rod,knife,bag";
            case "BUILDER" -> "hammer,saw,nails";
            case "MEDIC" -> "bandage,pills,bag";
            default -> "bat,tools,bag";
        };
    }

    public String baseOps() {
        return "morale=" + morale + " alarm=" + alarm + " journal=" + journal.size()
                + " clean=" + cleanClothes + " vehicleFuel=" + vehicleFuel;
    }

    public String nap() { morale = Math.min(100, morale + 4); return "morale=" + morale; }
    public String coffee() {
        if (baseWater < 1) return "no-water";
        baseWater--; morale = Math.min(100, morale + 3); return baseStock();
    }
    public String read() { morale = Math.min(100, morale + 2); return "morale=" + morale; }
    public String music() { morale = Math.min(100, morale + 2); return "morale=" + morale; }
    public String cards() { morale = Math.min(100, morale + 2); return "morale=" + morale; }
    public String shave() { morale = Math.min(100, morale + 1); return "morale=" + morale; }
    public String stretch() { morale = Math.min(100, morale + 1); return "morale=" + morale; }
    public String cleanWeapon() {
        if (baseMaterials < 1) return "no-materials";
        baseMaterials--; morale = Math.min(100, morale + 1); return baseStock();
    }
    public String inspectArmor() { alarm = Math.max(alarm, 0); return "armor ok alarm=" + alarm; }
    public String planDay() { record("plan"); return "journal=" + journal.size(); }

    public String buildFacility(String kind) {
        String name = personal.knox.npc.own.OwnBaseFacilities.normalize(kind);
        if (name.isEmpty()) return "invalid-facility";
        int level = facilities.getOrDefault(name, 0);
        if (level >= personal.knox.npc.own.OwnBaseFacilities.maxLevel(name)) return "max-level";
        int cost = personal.knox.npc.own.OwnBaseFacilities.cost(name, level);
        if (baseMaterials < cost) return "need-materials=" + cost;
        baseMaterials -= cost;
        facilities.put(name, level + 1);
        record("build " + name + "=" + (level + 1));
        return "built " + name + "=" + (level + 1) + " " + baseStock();
    }

    public String facilityTick() {
        if (facilities.isEmpty()) return "facilities=none";
        int food = 0, water = 0, materials = 0, ammo = 0, meds = 0;
        for (var entry : facilities.entrySet()) {
            int level = entry.getValue();
            switch (personal.knox.npc.own.OwnBaseFacilities.output(entry.getKey())) {
                case "food" -> food += level;
                case "water" -> water += level;
                case "materials" -> materials += level;
                case "ammo" -> ammo += level;
                case "meds" -> meds += level;
                default -> { }
            }
        }
        baseFood = Math.min(rules.get("foodCap"), baseFood + food);
        baseWater = Math.min(rules.get("waterCap"), baseWater + water);
        baseMaterials = Math.min(rules.get("materialsCap"), baseMaterials + materials);
        baseAmmo = Math.min(rules.get("ammoCap"), baseAmmo + ammo);
        baseMeds = Math.min(rules.get("medsCap"), baseMeds + meds);
        return "produced food=" + food + " water=" + water + " materials=" + materials
                + " ammo=" + ammo + " meds=" + meds;
    }

    public int facilityCost(String kind) { return personal.knox.npc.own.OwnBaseFacilities.cost(kind, facilities.getOrDefault(personal.knox.npc.own.OwnBaseFacilities.normalize(kind), 0)); }
    public String facilityUpgrade(String kind) { return buildFacility(kind); }
    public String facilityList() { return facilities(); }
    public String baseReport() { return baseStatus() + " facilities=" + facilityOutput(); }
    public String baseHelp() { return "FARM WATER KITCHEN WORKSHOP INFIRMARY LAUNDRY GENERATOR WATCHTOWER WALL GATE"; }

    public String alarmTick() {
        if (alarm > 0) alarm--;
        return "alarm=" + alarm;
    }
    public String addWounded(int count) { wounded = Math.max(0, Math.min(64, wounded + count)); return "wounded=" + wounded; }
    public String rotateWounded() { int rotated = Math.min(wounded, 4); wounded -= rotated; return "rotated=" + rotated + " wounded=" + wounded; }
    public String assignMedic(boolean value) { medicAssigned = value; return "medic=" + medicAssigned; }
    public String guardShift(int shift) { guardShift = Math.max(1, Math.min(3, shift)); return "shift=" + guardShift; }
    public String clearJournal() { journal.clear(); return "journal=0"; }
    public String demolishFacility(String kind) {
        String name = personal.knox.npc.own.OwnBaseFacilities.normalize(kind);
        if (name.isEmpty() || !facilities.containsKey(name)) return "not-built";
        facilities.remove(name); return "removed " + name;
    }
    public int facilityCount() { return facilities.size(); }
    public String baseStatus() {
        return "morale=" + morale + " alarm=" + alarm + " wounded=" + wounded + " facilities=" + facilities.size()
                + " medic=" + medicAssigned + " shift=" + guardShift + " " + baseStock();
    }
    public String resetBase() {
        morale = 50; alarm = 0; wounded = 0; medicAssigned = false; guardShift = 1; journal.clear();
        facilities.clear(); return baseStatus();
    }

    public String facilities() {
        if (facilities.isEmpty()) return "facilities=none";
        var out = new StringBuilder();
        facilities.forEach((k, v) -> out.append(k).append('=').append(v).append(';'));
        return out.toString();
    }

    public String facilityOutput() {
        var out = new StringBuilder();
        facilities.forEach((k, v) -> out.append(personal.knox.npc.own.OwnBaseFacilities.output(k)).append('=').append(v).append(';'));
        return out.toString();
    }

    public String sleep() { morale = Math.min(100, morale + 10); record("sleep"); return "morale=" + morale; }

    public String shower() {
        if (baseWater < 2) return "no-water";
        baseWater -= 2; morale = Math.min(100, morale + 2); record("shower");
        return baseStock();
    }

    public String fortifyWindow() {
        if (baseMaterials < 2) return "no-materials";
        baseMaterials -= 2; morale = Math.min(100, morale + 1); record("fortify");
        return baseStock();
    }

    public String watchtower() {
        if (baseMaterials < 5) return "no-materials";
        baseMaterials -= 5; alarm = Math.max(alarm, 1); record("watchtower");
        return baseStock();
    }

    public String radioBroadcast() { record("radio"); return "radio sent alarm=" + alarm; }

    public String trade() {
        if (baseFood < 2) return "no-food";
        baseFood -= 2; baseMaterials = Math.min(rules.get("materialsCap"), baseMaterials + 3);
        record("trade"); return baseStock();
    }

    public String train() {
        if (baseAmmo < 2) return "no-ammo";
        baseAmmo -= 2; morale = Math.min(100, morale + 1); record("train");
        return baseStock();
    }

    public String guardDuty() { morale = Math.min(100, morale + 1); record("guard"); return "morale=" + morale; }

    public String repairClothing() {
        if (cleanClothes <= 0) return "no-clean";
        cleanClothes--; record("clothing"); return "clean=" + cleanClothes;
    }

    public String cookRecipe() {
        if (baseFood < 2) return "no-food";
        baseFood -= 2; baseMeals += rules.get("cookMeals"); record("recipe");
        return baseStock();
    }

    public String craftAmmo() {
        if (baseMaterials < 2) return "no-materials";
        baseMaterials -= 2;
        baseAmmo = Math.min(120, baseAmmo + 5);
        return baseStock();
    }

    public String boilWater() {
        if (baseFuel < 1) return "no-fuel";
        baseFuel--;
        baseWater = Math.min(200, baseWater + 2);
        return baseStock();
    }

    public String fish() {
        if (baseWater < 1) return "no-water";
        baseWater--;
        baseFood = Math.min(200, baseFood + 2);
        return baseStock();
    }

    public String hunt() {
        if (baseAmmo < 1) return "no-ammo";
        baseAmmo--;
        baseFood = Math.min(200, baseFood + 3);
        return baseStock();
    }

    public String laundry() {
        if (baseWater < 1) return "no-water";
        baseWater--;
        baseLaundry++;
        cleanClothes++;
        return baseStock();
    }

    public String repair() {
        if (baseMaterials < 1) return "no-materials";
        baseMaterials--;
        return baseStock();
    }

    public String healWounded() {
        if (baseMeds <= 0) return "no-meds";
        baseMeds--;
        return "healed " + baseStock();
    }

    public String takeStock(int food, int water, int meds) {
        int f = Math.max(0, Math.min(food, baseMeals + baseFood));
        int w = Math.max(0, Math.min(water, baseWater));
        int m = Math.max(0, Math.min(meds, baseMeds));
        int meals = Math.min(f, baseMeals);
        baseMeals -= meals;
        baseFood = Math.max(0, baseFood - (f - meals));
        baseWater -= w;
        baseMeds -= m;
        return "took food=" + f + " water=" + w + " meds=" + m;
    }

    public String scavenge(int roll) {
        if (baseFood <= 0 || baseWater <= 0) return "no-supplies";
        baseFood--;
        baseWater--;
        int value = Math.floorMod(roll, 3);
        if (value == 0) { baseFood += 2; return "found food=" + baseStock(); }
        if (value == 1) { baseMeds += 1; return "found meds=" + baseStock(); }
        baseFood += 1;
        return "found food=" + baseStock();
    }

    public String baseDaily(int residents) {
        int people = Math.max(0, Math.min(64, residents));
        int mealsUsed = 0, waterUsed = 0;
        for (int i = 0; i < people; i++) {
            if (baseMeals > 0) { baseMeals--; mealsUsed++; }
            else if (baseFood > 0) { baseFood--; mealsUsed++; }
            if (baseWater > 0) { baseWater--; waterUsed++; }
        }
        if (people > 0 && (mealsUsed < people || waterUsed < people)) morale = Math.max(0, morale - 2);
        else if (people > 0) morale = Math.min(100, morale + 1);
        record("daily people=" + people);
        return "people=" + people + " meals=" + mealsUsed + " water=" + waterUsed
                + " morale=" + morale + " " + baseStock();
    }

    public String farmTick(boolean water) {
        farmStage = personal.knox.npc.own.OwnBaseFarm.tick(farmStage, water);
        if (farmStage >= personal.knox.npc.own.OwnBaseFarm.READY) {
            baseFood += 5;
            farmStage = personal.knox.npc.own.OwnBaseFarm.EMPTY;
            return "harvest=5 " + baseStock();
        }
        return "stage=" + farmStage;
    }

    public String farmState() { return "stage=" + farmStage + " " + baseStock(); }

    public String baseStock() {
        return "food=" + baseFood + " meals=" + baseMeals + " water=" + baseWater + " meds=" + baseMeds
                + " materials=" + baseMaterials + " fuel=" + baseFuel + " ammo=" + baseAmmo
                + " laundry=" + baseLaundry;
    }

    public String baseProduce(String profession) {
        String value = profession == null ? "" : profession.toUpperCase(java.util.Locale.ROOT);
        switch (value) {
            case "WATER" -> baseWater = Math.min(rules.get("waterCap"), baseWater + rules.get("waterYield"));
            case "FARMER" -> baseFood = Math.min(rules.get("foodCap"), baseFood + rules.get("farmYield"));
            case "HUNT" -> baseFood = Math.min(rules.get("foodCap"), baseFood + rules.get("huntYield"));
            case "FISH" -> baseFood = Math.min(rules.get("foodCap"), baseFood + rules.get("fishYield"));
            case "COOK" -> { return "cook"; }
            case "BUILD" -> baseMaterials = Math.min(rules.get("materialsCap"), baseMaterials + 2);
            case "CRAFT" -> baseMeds = Math.min(rules.get("medsCap"), baseMeds + 1);
            default -> { return "none"; }
        }
        return baseStock();
    }

    public void profession(String id, String value) {
        if (agent(id) == null || value == null || value.isBlank()) return;
        var parts = value.trim().toUpperCase(java.util.Locale.ROOT).split(",");
        var set = new java.util.LinkedHashSet<String>();
        for (var part : parts) if (!part.isBlank()) set.add(part.trim());
        if (set.isEmpty()) return;
        professions.put(id, set.iterator().next());
        professionSets.put(id, set);
    }

    public String profession(String id) { return professions.getOrDefault(id, "NONE"); }

    public String professions(String id) {
        var set = professionSets.get(id);
        return set == null || set.isEmpty() ? profession(id) : String.join(",", set);
    }

    public boolean hasProfession(String id, String value) {
        if (value == null) return false;
        var target = value.trim().toUpperCase(java.util.Locale.ROOT);
        for (var part : professions(id).split(",")) if (part.equals(target)) return true;
        return false;
    }

    public String assignProfessions(String id, String csv) {
        profession(id, csv);
        return professions(id);
    }

    public void groupMission(String groupId, double x, double y, double z) {
        groupMissions.put(groupId, new double[]{x, y, z});
    }

    public double[] groupMission(String groupId) {
        return groupMissions.get(groupId);
    }

    public int supplies(String id) {
        var agent = agent(id);
        return agent == null ? 0 : agent.supplies();
    }

    public void consumeSupply(String id, int amount) {
        if (amount <= 0) return;
        var agent = agent(id);
        if (agent == null) return;
        agents.put(id, agent.withSupplies(Math.max(0, agent.supplies() - amount)));
    }

    public void debugSetSupplies(String id, int amount) {
        var agent = agent(id);
        if (agent == null) return;
        agents.put(id, agent.withSupplies(Math.max(0, amount)));
    }

    public OwnNpcEvent addSupplies(String id, int amount) {
        if (amount < 0) throw new IllegalArgumentException("Invalid supplies");
        var agent = agents.get(id);
        if (agent == null) throw new IllegalArgumentException("Unknown agent");
        var updated = agent.withSupplies(agent.supplies() + amount);
        agents.put(id, updated);
        return new OwnNpcEvent(OwnNpcEvent.Type.NEEDS, id, updated.x(), updated.y(), updated.z(), "supplies");
    }

    public OwnNpcEvent damage(String id, double amount) {
        if (!Double.isFinite(amount) || amount <= 0) throw new IllegalArgumentException("Invalid damage");
        var agent = agents.get(id);
        if (agent == null) throw new IllegalArgumentException("Unknown agent");
        double health = Math.max(0, agent.state().health() - amount);
        if (health <= 0) {
            var removed = remove(id);
            return new OwnNpcEvent(OwnNpcEvent.Type.DIED, id, removed.x(), removed.y(), removed.z(), "dead");
        }
        agents.put(id, agent.withHealth(health));
        return new OwnNpcEvent(OwnNpcEvent.Type.NEEDS, id, agent.x(), agent.y(), agent.z(), "damage");
    }

    public OwnNpcEvent remove(String id) {
        var agent=agents.get(id);
        if(agent==null) throw new IllegalArgumentException("Unknown agent");
        int index=schedule.indexOf(id);
        agents.remove(id);schedule.remove(index);
        followLeaders.remove(id); followLeaders.entrySet().removeIf(entry -> entry.getValue().equals(id));
        orders.remove(id);targetZ.remove(id);lastNeedClock.remove(id);engineDriven.remove(id);
        pendingEvents.removeIf(event -> event.agentId().equals(id));
        if(index<cursor) cursor--;
        cursor=schedule.isEmpty() ? 0 : cursor%schedule.size();
        return new OwnNpcEvent(OwnNpcEvent.Type.REMOVED, id, agent.x(), agent.y(), agent.z(), "remove");
    }

    /** Rotate agents fairly, emitting at most budget events. Deferred NPCs retain
     * elapsed need time; an extra movement notification is delivered next call. */
    public List<OwnNpcEvent> tick(double hours, int budget) {
        if (!Double.isFinite(hours) || hours < 0 || budget < 0)
            throw new IllegalArgumentException("Invalid tick");
        double nextClock=needClock+hours*needRate;
        if(!Double.isFinite(nextClock)) throw new IllegalArgumentException("Need time overflow");
        needClock=nextClock;
        if(budget==0 || agents.isEmpty()) return List.of();
        var events = new ArrayList<OwnNpcEvent>();
        while(!pendingEvents.isEmpty() && events.size()<budget) events.add(pendingEvents.removeFirst());
        int processed=0;
        while(processed<schedule.size() && events.size()<budget) {
            String id=schedule.get(cursor);
            cursor=(cursor+1)%schedule.size();
            processed++;
            var agent=agents.get(id);
            var order = orders.getOrDefault(agent.id(), OwnNpcOrder.HOLD);
            if (order == OwnNpcOrder.FOLLOW) {
                agent = refreshLeaderFollowTarget(agent);
                double targetX = agent.targetX(), targetY = agent.targetY();
                double targetDistance = Math.hypot(targetX - agent.x(), targetY - agent.y());
                agent = targetDistance > 0.6 ? agent : agent.withTarget(agent.x(), agent.y());
                agents.put(agent.id(), agent);
            } else if (order == OwnNpcOrder.HOLD || order == OwnNpcOrder.REST) {
                agent = agent.withTarget(agent.x(), agent.y());
                agents.put(agent.id(), agent);
            }
            var nextState = NpcNeeds.tick(agent.state(),needClock-lastNeedClock.get(id));
            lastNeedClock.put(id,needClock);
            int supplies = agent.supplies();
            if (nextState.hunger() >= 0.6 && supplies > 0) {
                nextState = nextState.withNeeds(Math.max(0, nextState.hunger() - 0.5),
                        nextState.thirst(), nextState.fatigue());
                supplies--;
            }
            if (nextState.thirst() >= 0.6 && supplies > 0) {
                nextState = nextState.withNeeds(nextState.hunger(),
                        Math.max(0, nextState.thirst() - 0.5), nextState.fatigue());
                supplies--;
            }
            if (nextState.bleeding() && supplies > 0) {
                nextState = nextState.withBleeding(false);
                supplies--;
            }
            if (!nextState.bleeding() && !nextState.downed()
                    && nextState.hunger() < 0.6 && nextState.thirst() < 0.6) {
                nextState = nextState.withHealth(Math.min(100, nextState.health() + 2.0 * hours));
            }
            boolean drivenByEngine = engineDriven.contains(agent.id());
            double dx = agent.targetX() - agent.x();
            double dy = agent.targetY() - agent.y();
            double length = Math.hypot(dx, dy);
            double nx = agent.x();
            double ny = agent.y();
            if (!drivenByEngine && length > 1e-6) {
                double step = Math.min(STEP_METERS, length);
                nx += dx / length * step;
                ny += dy / length * step;
            }
            var updated = agent.moved(nx, ny, agent.z()).withState(nextState).withSupplies(supplies);
            agents.put(agent.id(), updated);
            events.add(new OwnNpcEvent(OwnNpcEvent.Type.NEEDS, agent.id(), nx, ny, agent.z(),
                    String.format(java.util.Locale.ROOT, "hunger=%.3f thirst=%.3f", nextState.hunger(), nextState.thirst())));
            if (!drivenByEngine && length > STEP_METERS) {
                var moved=new OwnNpcEvent(OwnNpcEvent.Type.MOVED,agent.id(),nx,ny,agent.z(),"step");
                if(events.size()<budget) events.add(moved);
                else pendingEvents.addLast(moved);
            }
        }
        return List.copyOf(events);
    }
}
