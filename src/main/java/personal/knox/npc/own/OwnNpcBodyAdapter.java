package personal.knox.npc.own;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;

/** Java-side body adapter via reflection: no compile-time dependency on Java 25 game classes. */
public final class OwnNpcBodyAdapter {
    /**
     * The renderer calls this small set on every 50 ms locomotion pulse.
     * Looking them up with Class.getMethod repeatedly was measurable work at
     * 16–64 active bodies, so resolve once per generated body class.  Missing
     * methods deliberately remain null: B42 compatibility still uses the
     * existing fallbacks instead of making a version-specific assumption.
     */
    private record MotionApi(Method getX, Method getY, Method getZ,
                             Method pathToLocationF, Method moveUnmodded,
                             Method moveForward, Method setDirectionAngle,
                             Method preupdate, Method update, Method postupdate) { }
    private static final ClassValue<MotionApi> MOTION_API = new ClassValue<>() {
        @Override protected MotionApi computeValue(Class<?> type) {
            return new MotionApi(
                    publicMethod(type, "getX"), publicMethod(type, "getY"), publicMethod(type, "getZ"),
                    publicMethod(type, "pathToLocationF", float.class, float.class, float.class),
                    publicMethod(type, "moveUnmodded", float.class, float.class),
                    publicMethod(type, "MoveForward", float.class, float.class, float.class, float.class),
                    publicMethod(type, "setDirectionAngle", float.class),
                    publicMethod(type, "preupdate"),
                    publicMethod(type, "update"), publicMethod(type, "postupdate"));
        }
    };
    private record AnimatorApi(Method currentState, Method setState, Method update) { }
    private record AnimationPlayerApi(Method multiTrack, Method animationClip, Method update) { }
    private record MultiTrackApi(Method count, Method trackAt) { }
    private record TrackApi(Method ragdoll, Method blendWeight, Method clip, Method name, Method layer) { }
    private static final ClassValue<AnimatorApi> ANIMATOR_API = new ClassValue<>() {
        @Override protected AnimatorApi computeValue(Class<?> type) {
            return new AnimatorApi(publicMethod(type, "getCurrentStateName"),
                    publicMethod(type, "setState", String.class), publicMethod(type, "update", float.class));
        }
    };
    private static final ClassValue<AnimationPlayerApi> ANIMATION_PLAYER_API = new ClassValue<>() {
        @Override protected AnimationPlayerApi computeValue(Class<?> type) {
            return new AnimationPlayerApi(publicMethod(type, "getMultiTrack"),
                    publicMethod(type, "getAnimationClip"), publicMethod(type, "Update"));
        }
    };
    private static final ClassValue<MultiTrackApi> MULTI_TRACK_API = new ClassValue<>() {
        @Override protected MultiTrackApi computeValue(Class<?> type) {
            return new MultiTrackApi(publicMethod(type, "getTrackCount"),
                    publicMethod(type, "getTrackAt", int.class));
        }
    };
    private static final ClassValue<TrackApi> TRACK_API = new ClassValue<>() {
        @Override protected TrackApi computeValue(Class<?> type) {
            return new TrackApi(publicMethod(type, "isRagdoll"), publicMethod(type, "getBlendWeight"),
                    publicMethod(type, "getClip"), publicMethod(type, "getName"), publicMethod(type, "getLayerIdx"));
        }
    };
    private static final ClassValue<java.util.Optional<Field>> CLIP_NAME_FIELD = new ClassValue<>() {
        @Override protected java.util.Optional<Field> computeValue(Class<?> type) {
            try { return java.util.Optional.of(type.getField("name")); }
            catch (Throwable ignored) { return java.util.Optional.empty(); }
        }
    };
    /**
     * B42 keeps the keyboard-derived player motion bit in IsoPlayer rather
     * than exposing a setter.  Generated companions do not have a keyboard
     * input pass, therefore cache the inherited field once per generated body
     * class and publish the already-computed Java locomotion intent directly.
     * This is strictly visual state: collision and coordinates still travel
     * through the engine movement calls below.
     */
    private static final ClassValue<java.util.Optional<Field>> PLAYER_MOVING_FIELD =
            new ClassValue<>() {
                @Override protected java.util.Optional<Field> computeValue(Class<?> type) {
                    for (Class<?> cursor = type; cursor != null; cursor = cursor.getSuperclass()) {
                        try {
                            Field field = cursor.getDeclaredField("isPlayerMoving");
                            if (field.getType() == boolean.class) {
                                field.setAccessible(true);
                                return java.util.Optional.of(field);
                            }
                        } catch (NoSuchFieldException ignored) {
                            // Continue through the generated subtype to IsoPlayer.
                        } catch (Throwable unavailable) {
                            return java.util.Optional.empty();
                        }
                    }
                    return java.util.Optional.empty();
                }
            };
    private final Map<String, Object> bodies = new HashMap<>();
    // The engine does not tick generated IsoPlayer bodies through its normal
    // player loop. Keep the last requested visual state here so the shared
    // locomotion controller can advance the real B42 animation graph without
    // repeatedly resetting a blend on every 50 ms pulse.
    private final Map<String, String> locomotionStates = new HashMap<>();
    // One diagnostic per body/state only.  Animation failures must be visible
    // during development without turning a per-frame failure into log I/O.
    private final Map<String, String> locomotionDiagnostics = new HashMap<>();
    // Evidence for the migration away from coordinate-like fallback movement.
    // Kept per NPC (not per pulse) so diagnostics add no hot-loop log I/O.
    private final Map<String, String> locomotionDrives = new HashMap<>();
    // A FOLLOW body temporarily retreats on an immediate melee threat, then
    // asks the shared layer to pick a new nearby leader point once safe.
    // This is intentionally a set rather than a new order: the player's
    // FOLLOW command and A-Life leader relation remain authoritative.
    private final java.util.Set<String> retreatingFollowers = new HashSet<>();
    // Fallback movement is expressed in tiles/second, not tiles/pulse.  This
    // lets the Java core receive a frame-rate visual pulse without making a
    // lower or higher frame rate change companion speed.
    private final Map<String, Long> locomotionPulseNanos = new HashMap<>();
    private final java.util.Set<String> pinnedBodies = new HashSet<>();
    private final Map<String, NpcIdentity> identities = new HashMap<>();
    private record PathState(double tx, double ty, java.util.List<OwnNpcPathfinder.Point> points, int index) { }
    private boolean unavailable;
    private boolean matchPlayerClothes;
    public void setMatchPlayerClothes(boolean value) { matchPlayerClothes = value; }

    private final Map<String, PathState> pathCache = new HashMap<>();
    // Traversal actions are asynchronous engine states.  Without this bounded
    // guard an NPC re-issued climbOverFence on every follow pulse while the
    // previous climb was still being processed.
    private final Map<String, Long> traversalRetryAt = new HashMap<>();
    // Knox records tried entrances instead of hammering a window forever.
    // Keep the same information per generated NPC/edge so a failed action
    // causes a bounded replan around that edge rather than a teleport or a
    // repeated OpenWindowState loop.
    private record WindowAttempt(String edge, long startedNanos) { }
    private final Map<String, WindowAttempt> windowAttempts = new HashMap<>();
    // A failed OpenWindow state means the local entrance is unusable right
    // now.  Excluding only its directed grid edge is insufficient: A* can
    // immediately select the diagonal neighbour of the same window and make
    // the NPC loop in front of it.  This short per-NPC avoidance window lets
    // it seek a door/fence route without changing other companions' choices.
    private static final long WINDOW_AVOID_NANOS = 30_000_000_000L;
    private final Map<String, Long> windowAvoidUntil = new HashMap<>();
    /** One physical door/window/fence edge may have only one active body action. */
    private record TraversalReservation(String id, long untilNanos,
                                        int fromX, int fromY, int z, int toX, int toY) { }
    private final Map<String, TraversalReservation> traversalReservations = new HashMap<>();
    // Fence climbing is asynchronous too. Treat an unfinished/failed fence
    // exactly like a tried window edge; otherwise a follower can receive the
    // same climb command forever and visibly run in place.
    private record FenceAttempt(String edge, long startedNanos) { }
    private final Map<String, FenceAttempt> fenceAttempts = new HashMap<>();
    private final Map<String, Long> blockedTraversalEdges = new HashMap<>();
    // A normal local route stays deliberately cheap.  After a real entrance
    // failure, Knox searches for another entrance rather than giving up on
    // the building boundary; grant that one replan a bounded wider search.
    private final java.util.Set<String> entranceReplans = new HashSet<>();
    private final Map<String, Object> lootObjects = new HashMap<>();
    private final Map<String, double[]> lastAim = new HashMap<>();
    private final Map<String, String> holstered = new HashMap<>();
    private final Map<String, String> pendingEquipment = new HashMap<>();
    private final Map<String, SetupTask> pendingSetups = new HashMap<>();
    private final Map<String, String> lastWeapon = new HashMap<>();
    private volatile String startingWeapon = "melee";
    private final OwnNpcPathRequests pathRequests = new OwnNpcPathRequests();
    private volatile int factionRangedChance = 40;
    private volatile int factionMeleeChance = 40;
    private final Map<String, Long> alertUntil = new HashMap<>();
    private final Map<String, Long> lastAlertSpeech = new HashMap<>();
    private volatile int alertChatterFrequency = 2;
    private final Map<String, Long> lastCare = new java.util.concurrent.ConcurrentHashMap<>();

    private long lastMoveLog;
    private long lastSyncLog;
    private int moveBudget = 8;
    private int spawnBudget = 2;
    private int activeBodyLimit = 12;
    private int moveSkip;
    private int syncBudgetMs = 8;
    private int bodyAdmissionIntervalMs = 500;
    // Frame-pulse work is deliberately measured separately from the slow
    // scheduler.  Viewpoint's render cost can otherwise make a scheduler
    // sample look like a pathfinding regression.
    private long pulseLastLogMillis;
    private long pulseCandidateCount;
    private long pulseSettledCount;
    private long pulseMoveCount;
    private long pulseNanos;
    private long lastBodyAdmissionNanos;
    private int syncCursor;
    private int locomotionCursor;
    private int startingLocomotionCursor;
    private long lastZombieAggro;
    private static final int ZOMBIE_TARGETER_CAP = 3;
    private static final double ARRIVAL_RADIUS = 0.45;
    // Retargeting is advisory to the B42 zombie brain.  A bounded fair slice
    // keeps it from continuously replacing the engine's path request when a
    // crowded scene contains many materialised NPCs.
    private static final int ZOMBIE_AGGRO_BUDGET = 32;
    private int zombieAggroCursor;
    private record ZombieAssignment(Object target, long assignedNanos) { }
    private final java.util.IdentityHashMap<Object, ZombieAssignment> zombieAssignments = new java.util.IdentityHashMap<>();
    private boolean preferRussianNames = false;
    private final Map<String, DismantleTask> dismantles = new HashMap<>();
    private record DismantleTask(OwnNpcDismantleJob job, Object object, double x, double y) { }
    /**
     * Main-thread engine work is deliberately staged: creating a rendered NPC
     * must not also dress it, fill its inventory and apply saved equipment in
     * a single frame.
     */
    private static final class SetupTask {
        private final Object descriptor;
        private final String faction;
        private int phase;

        private SetupTask(Object descriptor, String faction) {
            this.descriptor = descriptor;
            this.faction = faction;
        }
    }

    public int sync(OwnNpcLayer layer) { return syncInternal(layer, false); }
    public int syncBudgeted(OwnNpcLayer layer) { return syncInternal(layer, true); }

    /**
     * Shared low-cost locomotion service for every materialised NPC type.
     * It advances only existing body paths; decisions, needs, combat and body
     * promotion remain in the slower scheduler.  Starting companions are kept
     * first for responsiveness, while the remaining active bodies round-robin
     * through the same controller under one explicit budget.
     */
    public int pulseLocomotion(OwnNpcLayer layer, int bodyBudget) {
        if (layer == null || unavailable) return 0;
        long pulseStarted = System.nanoTime();
        int budget = Math.max(1, bodyBudget);
        var starting = new java.util.ArrayList<OwnNpcAgent>();
        var other = new java.util.ArrayList<OwnNpcAgent>();
        for (var agent : layer.agents()) {
            if (bodies.containsKey(agent.id())) {
                if (agent.id().startsWith("debug#")) starting.add(agent);
                else other.add(agent);
            }
        }
        // A direct party has at most four configured starting companions. They
        // are the player-visible group, so never make the fourth companion
        // miss an entire 50 ms pulse merely to reserve A-Life fairness.
        // Non-starting bodies get one extra bounded slot when present.
        int effectiveBudget = Math.max(budget,
                Math.min(4, starting.size()) + (other.isEmpty() ? 0 : 1));
        int moved = 0;
        int candidates = 0;
        int settled = 0;
        // A-Life and future factions must never starve behind a full starting
        // party. Reserve one of the bounded pulse slots for non-starting bodies
        // and round-robin both groups; direct companions still get the majority.
        int startingAllowance = Math.min(starting.size(), effectiveBudget);
        if (!starting.isEmpty()) {
            int start = startingLocomotionCursor % starting.size();
            int allowance = Math.min(startingAllowance, starting.size());
            for (int offset = 0; offset < allowance; offset++) {
                var agent = starting.get((start + offset) % starting.size());
                Object body = bodies.get(agent.id());
                if (body == null) continue;
                var live = layer.agent(agent.id());
                if (live == null) continue;
                candidates++;
                if (!needsLocomotionPulse(body, live.targetX(), live.targetY(), layer.targetZ(live.id()))) {
                    settled++;
                    if (needsIdleSettlement(idleState(agent.id()), body)) settleLocomotion(layer, live.id(), body);
                    continue;
                }
                move(layer, live.id(), body, live.x(), live.y(), live.z(),
                        live.targetX(), live.targetY(), layer.targetZ(live.id()));
                moved++;
            }
            startingLocomotionCursor = (start + allowance) % starting.size();
        }
        if (!other.isEmpty() && moved < effectiveBudget) {
            int start = locomotionCursor % other.size();
            int allowance = Math.min(effectiveBudget - moved, other.size());
            for (int offset = 0; offset < allowance; offset++) {
                var agent = other.get((start + offset) % other.size());
                Object body = bodies.get(agent.id());
                if (body == null) continue;
                var live = layer.agent(agent.id());
                if (live == null) continue;
                candidates++;
                if (!needsLocomotionPulse(body, live.targetX(), live.targetY(), layer.targetZ(live.id()))) {
                    settled++;
                    if (needsIdleSettlement(idleState(agent.id()), body)) settleLocomotion(layer, live.id(), body);
                    continue;
                }
                move(layer, live.id(), body, live.x(), live.y(), live.z(),
                        live.targetX(), live.targetY(), layer.targetZ(live.id()));
                moved++;
            }
            locomotionCursor = (start + allowance) % other.size();
        }
        recordPulsePerf(candidates, settled, moved, System.nanoTime() - pulseStarted);
        return moved;
    }

    private void recordPulsePerf(int candidates, int settled, int moved, long elapsedNanos) {
        pulseCandidateCount += Math.max(0, candidates);
        pulseSettledCount += Math.max(0, settled);
        pulseMoveCount += Math.max(0, moved);
        pulseNanos += Math.max(0, elapsedNanos);
        long now = System.currentTimeMillis();
        if (now - pulseLastLogMillis < 10_000L) return;
        if (pulseCandidateCount > 0) {
            long averageMicros = pulseNanos / Math.max(1L, pulseCandidateCount) / 1_000L;
            System.out.println("[PersonalKnox][perf-pulse] candidates=" + pulseCandidateCount
                    + " settled=" + pulseSettledCount + " moved=" + pulseMoveCount
                    + " avgUs=" + averageMicros + " bodies=" + bodies.size());
        }
        pulseLastLogMillis = now;
        pulseCandidateCount = 0;
        pulseSettledCount = 0;
        pulseMoveCount = 0;
        pulseNanos = 0;
    }

    /**
     * A rendered follower at its chosen personal point has no path to advance.
     * Calling the full B42 movement lifecycle for it on every render pulse is
     * pure overhead and can repeatedly restart its idle blend.  If the body
     * cannot be inspected, retain the conservative behaviour and let move()
     * decide instead.
     */
    private static boolean needsLocomotionPulse(Object body, double targetX, double targetY, double targetZ) {
        try {
            MotionApi motion = MOTION_API.get(body.getClass());
            double x = cachedCoordinate(motion.getX(), body);
            double y = cachedCoordinate(motion.getY(), body);
            double z = cachedCoordinate(motion.getZ(), body);
            return needsLocomotionPulse(x, y, z, targetX, targetY, targetZ);
        } catch (Throwable ignored) {
            return true;
        }
    }

    static boolean needsLocomotionPulse(double bodyX, double bodyY, double bodyZ,
                                        double targetX, double targetY, double targetZ) {
        if (!Double.isFinite(bodyX + bodyY + bodyZ + targetX + targetY + targetZ)) {
            throw new IllegalArgumentException("Non-finite locomotion point");
        }
        return Math.hypot(targetX - bodyX, targetY - bodyY) > ARRIVAL_RADIUS
                || Math.abs(targetZ - bodyZ) > 0.4;
    }

    private String idleState(String id) {
        return locomotionStates.getOrDefault(id, "");
    }

    private static boolean needsIdleSettlement(String recordedState, Object body) {
        if (!"idle".equals(recordedState)) return true;
        try {
            boolean moving = (boolean) body.getClass().getMethod("isMoving").invoke(body);
            boolean playerMoving = (boolean) body.getClass().getMethod("isPlayerMoving").invoke(body);
            return needsIdleSettlement(recordedState, moving, playerMoving);
        } catch (Throwable ignored) {
            // State was already settled; do not turn an unavailable optional
            // diagnostic method into work on every visual pulse.
            return false;
        }
    }

    static boolean needsIdleSettlement(String recordedState, boolean moving, boolean playerMoving) {
        return !"idle".equals(recordedState) || moving || playerMoving;
    }

    private void settleLocomotion(OwnNpcLayer layer, String id, Object body) {
        locomotionDrives.put(id, "idle");
        clearLocomotionInput(body);
        animateLocomotion(id, body, false, false);
        syncLiveBodyPosition(layer, id, body);
    }

    /** Releases our pending control without forcing an idle animator over a B42 traversal action. */
    private static void clearLocomotionInput(Object body) {
        OwnNpcAnimationIntent.setMotion(body, 0f, 0f, false);
        invoke(body, "setVariable", new Class<?>[]{String.class, boolean.class}, "bMoving", false);
        invoke(body, "setVariable", new Class<?>[]{String.class, boolean.class}, "bRunning", false);
        invoke(body, "setMoving", new Class<?>[]{boolean.class}, false);
        invoke(body, "setRunning", new Class<?>[]{boolean.class}, false);
    }

    /** Compatibility bridge for old callers; all materialised agents now share the controller. */
    public int pulseStartingFollowers(OwnNpcLayer layer) {
        return pulseLocomotion(layer, 4);
    }

    /**
     * Knox-style materialised follow-point service.  A companion receives a
     * real free square on the leader's side of a door/window, not a synthetic
     * ring coordinate.  It is a reusable API: callers supply the layer and
     * never need to know about reflection, squares or body reservations.
     */
    public int refreshLiveFollowPoints(OwnNpcLayer layer) {
        if (layer == null || unavailable) return 0;
        try {
            Object cell = currentCell();
            if (cell == null) return layer.refreshFollowTargets();
            return layer.refreshFollowTargets((id, x, y, z, radius, agents) ->
                    findFreeFollowSquare(cell, id, x, y, z, radius, agents));
        } catch (Throwable ignored) {
            return layer.refreshFollowTargets();
        }
    }

    private double[] findFreeFollowSquare(Object cell, String id, double leaderX, double leaderY,
            double leaderZ, double radius, java.util.List<OwnNpcAgent> agents) {
        int centreX = (int) Math.floor(leaderX);
        int centreY = (int) Math.floor(leaderY);
        int limit = Math.max(1, (int) Math.ceil(radius));
        // Knox seeks a nearby square in a deterministic search and reserves
        // it.  Sort by distance then stable id rotation so four followers do
        // not race toward the same window edge on each pulse.
        var candidates = new java.util.ArrayList<int[]>();
        for (int dy = -limit; dy <= limit; dy++) for (int dx = -limit; dx <= limit; dx++) {
            if (dx == 0 && dy == 0) continue;
            double distance = Math.hypot(dx, dy);
            if (distance <= radius + 0.30) candidates.add(new int[]{centreX + dx, centreY + dy});
        }
        candidates.sort(java.util.Comparator.comparingDouble(p -> Math.hypot(p[0] - leaderX, p[1] - leaderY)));
        int rotate = candidates.isEmpty() ? 0 : Math.floorMod(id.hashCode(), candidates.size());
        for (int offset = 0; offset < candidates.size(); offset++) {
            int[] point = candidates.get((offset + rotate) % candidates.size());
            if (followSquareUsable(cell, point[0], point[1], (int) leaderZ, leaderX, leaderY, agents, id))
                return new double[]{point[0] + 0.5, point[1] + 0.5};
        }
        return null;
    }

    private static boolean followSquareUsable(Object cell, int x, int y, int z, double leaderX,
            double leaderY, java.util.List<OwnNpcAgent> agents, String id) {
        try {
            Object square = cell.getClass().getMethod("getGridSquare", int.class, int.class, int.class)
                    .invoke(cell, x, y, z);
            Object leaderSquare = cell.getClass().getMethod("getGridSquare", int.class, int.class, int.class)
                    .invoke(cell, (int) leaderX, (int) leaderY, z);
            if (square == null || leaderSquare == null
                    || !(boolean) square.getClass().getMethod("isFree", boolean.class).invoke(square, true)
                    || !((java.util.Collection<?>) square.getClass().getMethod("getMovingObjects").invoke(square)).isEmpty()) return false;
            // Do not pick a target across a closed door/window.  The regular
            // route can still cross it through the action state machine, but
            // the personal target must remain on the leader's reachable side.
            Class<?> squareClass = Class.forName("zombie.iso.IsoGridSquare");
            if ((boolean) leaderSquare.getClass().getMethod("isBlockedTo", squareClass).invoke(leaderSquare, square)) return false;
            for (var other : agents) {
                if (!other.id().equals(id) && Math.hypot(other.targetX() - (x + .5), other.targetY() - (y + .5)) < .85) return false;
            }
            return true;
        } catch (Throwable ignored) { return false; }
    }

    /** Threatened agents are processed before the round-robin budget can skip them. */
    static java.util.List<String> threatFirstOrder(java.util.List<String> ids,
            java.util.Map<String, Long> alerts, java.util.Set<String> aiming, long now, int cursor) {
        var first = new java.util.ArrayList<String>();
        var rest = new java.util.ArrayList<String>();
        int total = ids.size();
        for (int k = 0; k < total; k++) {
            String id = ids.get((cursor + k) % total);
            Long until = alerts.get(id);
            if ((until != null && until > now) || aiming.contains(id)) first.add(id);
            else rest.add(id);
        }
        first.addAll(rest);
        return first;
    }

    private int syncInternal(OwnNpcLayer layer, boolean budgeted) {
        if (layer == null) throw new IllegalArgumentException("Missing layer");
        if (pathCache.size() > 128) pathCache.clear();
        if (unavailable) return 0;
        long syncStarted = System.nanoTime();
        pruneTraversalReservations(syncStarted);
        long moveNs = 0;
        try {
            Object cell = currentCell();
            if (cell == null) return 0;
            finishPendingSetups(1);
            var seen = new HashSet<String>();
            double[] playerPos = playerPosition();
            var zombies = playerPos == null ? zombieSnapshot(cell)
                    : zombieSnapshotNear(cell, playerPos[0], playerPos[1], 40);
            if (layer.alarm() > 0) {
                try { layer.guardBase(); } catch (Throwable ignored) { }
            }
            var agents = layer.agents();
            var activeIds = OwnNpcBodySelection.select(agents,
                    playerPos == null ? 0 : playerPos[0], playerPos == null ? 0 : playerPos[1], activeBodyLimit, pinnedBodies);
            for (var id : new HashSet<>(bodies.keySet())) {
                if (!activeIds.contains(id)) removeBody(id);
            }
            var activeAgents = new java.util.ArrayList<OwnNpcAgent>();
            int spawned = 0;
            long admissionNow = System.nanoTime();
            boolean admissionOpen = mayAdmitBody(admissionNow, lastBodyAdmissionNanos,
                    bodyAdmissionIntervalMs, false);
            for (var agent : agents) {
                seen.add(agent.id());
                if (!activeIds.contains(agent.id())) continue;
                activeAgents.add(agent);
                if (bodies.get(agent.id()) == null) {
                    if (budgeted && spawned >= spawnBudget) continue;
                    boolean pinned = pinnedBodies.contains(agent.id());
                    if (budgeted && !pinned && !admissionOpen) continue;
                    try {
                        // Pass the exact fractional position: the (int) cast collapsed a
                        // 0.9-spaced formation into one shared square.
                        Object created = create(cell, agent.id(), agent.x(), agent.y(),
                                agent.z(), agent.factionId());
                        if (created != null) {
                            bodies.put(agent.id(), created);
                            spawned++;
                            if (!pinned) {
                                lastBodyAdmissionNanos = admissionNow;
                                // One expensive IsoPlayer constructor per admission slot.
                                admissionOpen = false;
                            }
                        }
                    } catch (Throwable spawnError) {
                        System.out.println("[PersonalKnox] Own body spawn skipped " + agent.id()
                                + ": " + spawnError.getMessage());
                    }
                }
            }
            int totalAgents = activeAgents.size();
            int startAgent = totalAgents == 0 ? 0 : syncCursor % totalAgents;
            int processed = 0;
            long budgetNanos = syncBudgetMs * 1_000_000L;
            var agentById = new java.util.HashMap<String, OwnNpcAgent>();
            for (var agent : activeAgents) agentById.put(agent.id(), agent);
            // A visible B42 body is the sole owner of its physical location.
            // Keep the strategic layer for needs/orders only; otherwise its
            // coarse two-second step drags a follower back while PathFind is
            // opening a window or taking a detour.
            for (var agent : layer.agents()) layer.setEngineDriven(agent.id(), bodies.containsKey(agent.id()));
            var syncOrder = threatFirstOrder(
                    activeAgents.stream().map(OwnNpcAgent::id).toList(),
                    alertUntil, lastAim.keySet(), System.currentTimeMillis(), startAgent);
            for (int k = 0; k < totalAgents; k++) {
                if (budgeted && processed > 0 && System.nanoTime() - syncStarted >= budgetNanos) break;
                var agent = agentById.get(syncOrder.get(k));
                int agentIndex = k;
                processed++;
                Object body = bodies.get(agent.id());
                if (body != null) {
                    rememberWeapon(agent.id(), body);
                    boolean harmed = syncHealth(layer, agent.id(), body);
                    // A real B42 damage event is the strongest possible
                    // threat signal.  It must not wait for the next zombie
                    // target scan: the hurt NPC raises its own alert, enters
                    // the normal combat/retreat path and can call for help.
                    if (harmed) {
                        raiseAlert(agent.id(), System.currentTimeMillis());
                        System.out.println("[PersonalKnox][engine-damage] id=" + agent.id()
                                + " health=" + String.format(java.util.Locale.ROOT, "%.1f", agent.state().health()));
                    }
                    var currentAgent = layer.agent(agent.id());
                    if (currentAgent == null) {
                        removeBody(agent.id());
                        continue;
                    }
                    boolean threatened = combatRelevant(layer, currentAgent, body, zombies, playerPos,
                            System.currentTimeMillis()) || lastAim.containsKey(agent.id());
                    if (!threatened && retreatingFollowers.remove(currentAgent.id())) {
                        layer.requestFollowRefresh(currentAgent.id());
                        System.out.println("[PersonalKnox][own-combat] rejoin=" + currentAgent.id());
                    }
                    if (currentAgent.state().bleeding() || currentAgent.state().health() < 99) {
                        autoCare(agent.id(), body, layer);
                    }
                    if (threatened) {
                        var nearby = zombies;
                        try {
                            double bx = ((Number) body.getClass().getMethod("getX").invoke(body)).doubleValue();
                            double by = ((Number) body.getClass().getMethod("getY").invoke(body)).doubleValue();
                            if (playerPos != null
                                    && Math.hypot(playerPos[0] - bx, playerPos[1] - by) > 36) {
                                nearby = zombieSnapshotNear(cell, bx, by, 16);
                            }
                        } catch (Throwable ignored) { }
                        attack(agent.id(), body, nearby);
                        autoWeapon(agent.id(), true);
                        retreat(layer, currentAgent.id(), body, currentAgent);
                    }
                    if (currentAgent.state().hunger() >= 0.6 || currentAgent.state().thirst() >= 0.6) {
                        autoConsume(layer, currentAgent.id(), body, currentAgent);
                    }
                }
                if (dismantles.containsKey(agent.id())) {
                    String state = tickDismantle(agent.id(), 2.0);
                    if (state.startsWith("DONE:")) {
                        System.out.println("[PersonalKnox][own-dismantle] " + agent.id() + " " + state);
                    }
                }
                if (layer.agent(agent.id()) == null) {
                    removeBody(agent.id());
                    continue;
                }
                if (body == null) continue;
                if (layer.orderOf(agent.id()) == OwnNpcOrder.LOOT) {
                    double[] loot = findLoot(cell, agent.x(), agent.y(), agent.z(), agent.id());
                    if (loot != null) {
                        layer.order(agent.id(), loot[0], loot[1]);
                        if (Math.hypot(agent.x() - loot[0], agent.y() - loot[1]) < 1.8) loot(agent.id(), body, layer);
                    }
                }
                if (agent.id().startsWith("own-faction") && layer.orderOf(agent.id()) == OwnNpcOrder.GUARD
                        && Math.hypot(agent.targetX() - agent.x(), agent.targetY() - agent.y()) < 1.2) {
                    double nx = agent.x() + java.util.concurrent.ThreadLocalRandom.current().nextDouble(-6, 6);
                    double ny = agent.y() + java.util.concurrent.ThreadLocalRandom.current().nextDouble(-6, 6);
                    layer.order(agent.id(), OwnNpcOrder.GUARD, nx, ny);
                }
                double tx = agent.targetX(), ty = agent.targetY();
                // The layer already owns formation targets. Offsetting again makes
                // the body miss that target indefinitely and repeats a group scan.
                double targetZ = layer.targetZ(agent.id());
                if ((Math.hypot(tx - agent.x(), ty - agent.y()) > ARRIVAL_RADIUS
                        || Math.abs(targetZ - agent.z()) > 0.4)
                        && agentIndex >= moveSkip && agentIndex < moveSkip + moveBudget) {
                    long moveStarted = System.nanoTime();
                    move(layer, agent.id(), body, agent.x(), agent.y(), agent.z(), tx, ty, targetZ);
                    moveNs += System.nanoTime() - moveStarted;
                }
            }
            if (totalAgents > 0) syncCursor = (startAgent + processed) % totalAgents;
            if (processed > 0) moveSkip = (moveSkip + Math.min(moveBudget, processed)) % processed;
            alertUntil.entrySet().removeIf(entry -> entry.getValue() <= System.currentTimeMillis());
            if (System.currentTimeMillis() - lastMoveLog >= 10_000L) {
                lastMoveLog = System.currentTimeMillis();
                for (var agent : layer.agents()) {
                    var body = bodies.get(agent.id());
                    if (body == null) continue;
                    System.out.println("[PersonalKnox][own-render] " + inspect(agent.id()));
                    try {
                        System.out.println("[PersonalKnox][own-body-move] " + agent.id()
                                + " body=" + body.getClass().getMethod("getX").invoke(body) + ","
                                + body.getClass().getMethod("getY").invoke(body)
                                + " agent=" + String.format(java.util.Locale.ROOT, "%.1f,%.1f", agent.x(), agent.y())
                                + " target=" + String.format(java.util.Locale.ROOT, "%.1f,%.1f", agent.targetX(), agent.targetY()));
                    } catch (Throwable ignored) { }
                    break;
                }
            }
            var stale = new HashSet<>(bodies.keySet());
            stale.removeAll(seen);
            for (var id : stale) {
                removeBody(id);
            }
            long elapsedMs = (System.nanoTime() - syncStarted) / 1_000_000L;
            if (elapsedMs >= 20 || System.currentTimeMillis() - lastSyncLog >= 60_000L) {
                lastSyncLog = System.currentTimeMillis();
                System.out.println("[PersonalKnox][perf] bodySyncMs=" + elapsedMs
                        + " moveMs=" + (moveNs / 1_000_000L)
                        + " processed=" + processed
                        + " bodies=" + bodies.size()
                        + " fps=" + fps());
            }
            return bodies.size();
        } catch (Throwable error) {
            unavailable = true;
            System.out.println("[PersonalKnox] Own body adapter unavailable: " + error);
            return 0;
        }
    }

    public int count() { return bodies.size(); }
    public void pinBody(String id) { if (id != null && !id.isBlank()) pinnedBodies.add(id); }
    public void setMoveBudget(int value) { moveBudget = Math.max(1, Math.min(64, value)); }
    public void setSpawnBudget(int value) { spawnBudget = Math.max(1, Math.min(8, value)); }
    public void setAlertChatterFrequency(int value) { alertChatterFrequency = Math.max(0, Math.min(3, value)); }
    public void setActiveBodyLimit(int value) { activeBodyLimit = Math.max(4, Math.min(64, value)); }
    public void setSyncBudgetMs(int value) { syncBudgetMs = Math.max(2, Math.min(50, value)); }
    public void setBodyAdmissionIntervalMs(int value) { bodyAdmissionIntervalMs = Math.max(0, Math.min(2_000, value)); }

    static boolean mayAdmitBody(long nowNanos, long previousNanos, int intervalMs, boolean pinned) {
        if (nowNanos < 0 || previousNanos < 0 || intervalMs < 0) throw new IllegalArgumentException("Invalid admission time");
        if (pinned || intervalMs == 0 || previousNanos == 0) return true;
        return nowNanos - previousNanos >= intervalMs * 1_000_000L;
    }

    private void removeBody(String id) {
        Object body = bodies.remove(id);
        locomotionStates.remove(id);
        locomotionDiagnostics.remove(id);
        locomotionDrives.remove(id);
        retreatingFollowers.remove(id);
        locomotionPulseNanos.remove(id);
        pathRequests.remove(id);
        pathRequests.removeWaypoint(id);
        pinnedBodies.remove(id);
        pathCache.remove(id);
        traversalRetryAt.remove(id);
        windowAttempts.remove(id);
        windowAvoidUntil.remove(id);
        traversalReservations.entrySet().removeIf(entry -> entry.getValue().id().equals(id));
        blockedTraversalEdges.keySet().removeIf(key -> key.startsWith(id + "|"));
        pendingSetups.remove(id);
        dismantles.remove(id);
        if (body == null) return;
        OwnNpcAnimationIntent.unregister(body);
        call(body, "removeFromWorld");
        call(body, "removeFromSquare");
    }
    public void setPreferRussianNames(boolean value) { preferRussianNames = value; }
    public String nearbyObstacle(String id) {
        Object body = bodies.get(id);
        if (body == null) return "";
        try {
            Object square = body.getClass().getMethod("getCurrentSquare").invoke(body);
            if (square == null) return "";
            Object objects = square.getClass().getMethod("getObjects").invoke(square);
            int size = (int) objects.getClass().getMethod("size").invoke(objects);
            for (int i = 0; i < size; i++) {
                Object object = objects.getClass().getMethod("get", int.class).invoke(objects, i);
                if (object == null) continue;
                try { return OwnNpcToolUse.classify(object.getClass().getName()).name(); }
                catch (IllegalArgumentException ignored) { }
            }
        } catch (Throwable ignored) { }
        return "";
    }

    public String plan(String id, String obstacleName) {
        try {
            var obstacle = OwnNpcToolUse.Obstacle.valueOf(obstacleName);
            var tools = tools(id);
            if (!OwnNpcToolUse.canDismantle(tools, obstacle)) return "";
            var plan = OwnNpcToolUse.plan(tools, obstacle, woodwork(id));
            return String.format(java.util.Locale.ROOT, "%d|%.1f|%.1f", plan.seconds(), plan.noise(), plan.wear());
        } catch (Throwable ignored) {
            return "";
        }
    }

    public String position(String id) {
        Object body = bodies.get(id);
        if (body == null) return "";
        try {
            return String.format(java.util.Locale.ROOT, "x=%.2f y=%.2f",
                    ((Number) body.getClass().getMethod("getX").invoke(body)).doubleValue(),
                    ((Number) body.getClass().getMethod("getY").invoke(body)).doubleValue());
        } catch (Throwable error) { return ""; }
    }

    public String debugFindObstacle(String id) {
        Object body = bodies.get(id);
        if (body == null) return "";
        try {
            Object cell = currentCell();
            double bx = ((Number) body.getClass().getMethod("getX").invoke(body)).doubleValue();
            double by = ((Number) body.getClass().getMethod("getY").invoke(body)).doubleValue();
            double bz = ((Number) body.getClass().getMethod("getZ").invoke(body)).doubleValue();
            var tools = tools(id);
            for (int dx = -6; dx <= 6; dx++) for (int dy = -6; dy <= 6; dy++) {
                Object square = cell.getClass().getMethod("getGridSquare", int.class, int.class, int.class)
                        .invoke(cell, (int) bx + dx, (int) by + dy, (int) bz);
                if (square == null) continue;
                Object objects = square.getClass().getMethod("getObjects").invoke(square);
                int size = (int) objects.getClass().getMethod("size").invoke(objects);
                for (int i = 0; i < size; i++) {
                    Object object = objects.getClass().getMethod("get", int.class).invoke(objects, i);
                    if (object == null) continue;
                    OwnNpcToolUse.Obstacle obstacle;
                    try { obstacle = OwnNpcToolUse.classify(object.getClass().getName()); }
                    catch (IllegalArgumentException unknown) { continue; }
                    if (!OwnNpcToolUse.canDismantle(tools, obstacle)) continue;
                    body.getClass().getMethod("setX", float.class).invoke(body, (float) ((int) bx + dx) + 0.5f);
                    body.getClass().getMethod("setY", float.class).invoke(body, (float) ((int) by + dy) + 0.5f);
                    body.getClass().getMethod("setCurrentSquare", Class.forName("zombie.iso.IsoGridSquare"))
                            .invoke(body, square);
                    return obstacle.name();
                }
            }
        } catch (Throwable ignored) { }
        return "";
    }

    public String startDismantle(String id) {
        return startDismantle(id, Double.NaN, Double.NaN);
    }

    public String startDismantle(String id, double targetX, double targetY) {
        Object body = bodies.get(id);
        if (body == null) return "";
        try {
            Object square = null;
            Object cell = currentCell();
            if (cell != null && Double.isFinite(targetX + targetY)) {
                try {
                    square = cell.getClass().getMethod("getGridSquare", int.class, int.class, int.class)
                            .invoke(cell, (int) targetX, (int) targetY,
                                    (int) ((Number) body.getClass().getMethod("getZ").invoke(body)).doubleValue());
                } catch (Throwable ignored) { }
            }
            if (square == null) square = body.getClass().getMethod("getCurrentSquare").invoke(body);
            if (square == null) return "";
            Object objects = square.getClass().getMethod("getObjects").invoke(square);
            int size = (int) objects.getClass().getMethod("size").invoke(objects);
            var tools = tools(id);
            for (int i = 0; i < size; i++) {
                Object object = objects.getClass().getMethod("get", int.class).invoke(objects, i);
                if (object == null) continue;
                OwnNpcToolUse.Obstacle obstacle;
                try { obstacle = OwnNpcToolUse.classify(object.getClass().getName()); }
                catch (IllegalArgumentException unknown) { continue; }
                if (!OwnNpcToolUse.canDismantle(tools, obstacle)) continue;
                if (obstacle == OwnNpcToolUse.Obstacle.DOOR) {
                    try { object.getClass().getMethod("setOpen", boolean.class).invoke(object, true); }
                    catch (Throwable ignored) { call(object, "removeFromWorld"); }
                    return "DOOR_OPEN";
                }
                double ox = ((Number) object.getClass().getMethod("getX").invoke(object)).doubleValue();
                double oy = ((Number) object.getClass().getMethod("getY").invoke(object)).doubleValue();
                dismantles.put(id, new DismantleTask(OwnNpcDismantleJob.start(tools, obstacle, woodwork(id)), object, ox, oy));
                return obstacle.name();
            }
        } catch (Throwable ignored) { }
        return "";
    }

    public String tickDismantle(String id, double seconds) {
        var task = dismantles.get(id);
        if (task == null) return "";
        try {
            Object body = bodies.get(id);
            if (body == null) { dismantles.remove(id); return ""; }
            double bx = ((Number) body.getClass().getMethod("getX").invoke(body)).doubleValue();
            double by = ((Number) body.getClass().getMethod("getY").invoke(body)).doubleValue();
            if (Math.hypot(bx - task.x(), by - task.y()) > 2.5) {
                dismantles.remove(id);
                return "CANCELLED";
            }
            task.job().tick(seconds);
            if (task.job().done()) {
                call(task.object(), "removeFromWorld");
                dismantles.remove(id);
                return "DONE:" + task.job().obstacle().name();
            }
            return String.format(java.util.Locale.ROOT, "%.1f", task.job().remaining());
        } catch (Throwable ignored) {
            return "";
        }
    }

    public String dismantleNearby(String id) {
        Object body = bodies.get(id);
        if (body == null) return "";
        try {
            Object square = body.getClass().getMethod("getCurrentSquare").invoke(body);
            if (square == null) return "";
            Object objects = square.getClass().getMethod("getObjects").invoke(square);
            int size = (int) objects.getClass().getMethod("size").invoke(objects);
            var tools = tools(id);
            for (int i = 0; i < size; i++) {
                Object object = objects.getClass().getMethod("get", int.class).invoke(objects, i);
                if (object == null) continue;
                OwnNpcToolUse.Obstacle obstacle;
                try {
                    obstacle = OwnNpcToolUse.classify(object.getClass().getName());
                } catch (IllegalArgumentException unknown) {
                    continue;
                }
                if (!OwnNpcToolUse.canDismantle(tools, obstacle)) continue;
                if (obstacle == OwnNpcToolUse.Obstacle.DOOR) {
                    try { object.getClass().getMethod("setOpen", boolean.class).invoke(object, true); }
                    catch (Throwable ignored) { call(object, "removeFromWorld"); }
                    return "DOOR_OPEN";
                }
                call(object, "removeFromWorld");
                return obstacle.name();
            }
        } catch (Throwable ignored) { }
        return "";
    }

    private int woodwork(String id) {
        Object body = bodies.get(id);
        if (body == null) return 0;
        try {
            Class<?> perks = Class.forName("zombie.characters.skills.PerkFactory$Perks");
            Object woodwork = perks.getField("Woodwork").get(null);
            return ((Number) body.getClass().getMethod("getPerkLevel", woodwork.getClass()).invoke(body, woodwork)).intValue();
        } catch (Throwable ignored) {
            return 0;
        }
    }

    public java.util.Set<OwnNpcToolUse.Tool> tools(String id) {
        Object body = bodies.get(id);
        if (body == null) return java.util.Set.of();
        try {
            Object inventory = body.getClass().getMethod("getInventory").invoke(body);
            Object items = inventory.getClass().getMethod("getItems").invoke(inventory);
            int size = (int) items.getClass().getMethod("size").invoke(items);
            var types = new java.util.ArrayList<String>();
            for (int i = 0; i < size; i++) {
                Object item = items.getClass().getMethod("get", int.class).invoke(items, i);
                if (item == null) continue;
                try {
                    types.add(String.valueOf(item.getClass().getMethod("getFullType").invoke(item)));
                } catch (NoSuchMethodException missing) {
                    types.add(String.valueOf(item.getClass().getMethod("getType").invoke(item)));
                }
            }
            return OwnNpcToolUse.fromItems(types);
        } catch (Throwable ignored) {
            return java.util.Set.of();
        }
    }


    /** Bounded search at spawn time only, never a per-frame world scan. */
    public static double[] spawnPosition(Object player) {
        return spawnPosition(player, 0);
    }

    public static double[] spawnPosition(Object player, int offset) {
        if(player==null || offset < 0) throw new IllegalArgumentException("Missing player or offset");
        try {
            Object cell=currentCell();
            int x=(int)Math.floor(((Number)player.getClass().getMethod("getX").invoke(player)).doubleValue());
            int y=(int)Math.floor(((Number)player.getClass().getMethod("getY").invoke(player)).doubleValue());
            int z=(int)Math.floor(((Number)player.getClass().getMethod("getZ").invoke(player)).doubleValue());
            var squareAt=cell.getClass().getMethod("getGridSquare",int.class,int.class,int.class);
            int free = 0;
            for(int radius=1;radius<=4;radius++) for(int dx=-radius;dx<=radius;dx++) for(int dy=-radius;dy<=radius;dy++) {
                if(Math.max(Math.abs(dx),Math.abs(dy))!=radius) continue;
                Object square=squareAt.invoke(cell,x+dx,y+dy,z);
                if(square!=null && (boolean)square.getClass().getMethod("isFree",boolean.class).invoke(square,false)) {
                    if (free++ >= offset) return new double[]{x+dx+0.5,y+dy+0.5,z};
                }
            }
            throw new IllegalStateException("No free loaded square near player");
        } catch(ReflectiveOperationException error) { throw new IllegalStateException("Cannot select NPC spawn square",error); }
    }

    public boolean ready(String id) {
        Object body=bodies.get(id);
        if(body==null) return false;
        try {
            Object cell=currentCell();
            Object square=body.getClass().getMethod("getCurrentSquare").invoke(body);
            Object player=Class.forName("zombie.characters.IsoPlayer").getMethod("getInstance").invoke(null);
            return square!=null && body!=player
                    && ((java.util.Collection<?>)square.getClass().getMethod("getMovingObjects").invoke(square)).contains(body)
                    && (boolean)body.getClass().getMethod("hasActiveModel").invoke(body)
                    && !(boolean)body.getClass().getMethod("isDead").invoke(body);
        } catch(Exception error) { return false; }
    }

    public String worn(String id) {
        Object body = bodies.get(id);
        if (body == null) return "";
        try {
            Object worn = body.getClass().getMethod("getWornItems").invoke(body);
            int size = (int) worn.getClass().getMethod("size").invoke(worn);
            var names = new StringBuilder();
            for (int i = 0; i < size; i++) {
                Object entry = worn.getClass().getMethod("get", int.class).invoke(worn, i);
                Object item = entry.getClass().getMethod("getItem").invoke(entry);
                if (item == null) continue;
                if (names.length() > 0) names.append(',');
                names.append(item.getClass().getMethod("getType").invoke(item));
            }
            return names.toString();
        } catch (Exception error) { return ""; }
    }

    public Object body(String id) { return bodies.get(id); }

    public void debugAttack(String id) {
        Object body = bodies.get(id);
        if (body == null) return;
        try { attack(id, body, zombieSnapshot(currentCell())); } catch (Throwable ignored) { }
    }

    /** Diagnostic for the threat-response path: health plus why the alerted NPC did not strike. */
    public String debugThreatSummary(Object zombie) {
        if (zombie == null) return "health=-1";
        double health;
        try {
            health = ((Number) zombie.getClass().getMethod("getHealth").invoke(zombie)).doubleValue();
        } catch (Throwable error) { return "health=-1 probe=" + error.getClass().getSimpleName(); }
        var why = new StringBuilder();
        if (alertUntil.isEmpty()) why.append("no-alerts");
        else {
            long now = System.currentTimeMillis();
            int active = 0;
            for (var until : alertUntil.values()) if (until > now) active++;
            why.append("alerts=").append(active);
        }
        why.append(" aiming=").append(lastAim.size());
        try {
            double[] pp = playerPosition();
            double zx0 = ((Number) zombie.getClass().getMethod("getX").invoke(zombie)).doubleValue();
            double zy0 = ((Number) zombie.getClass().getMethod("getY").invoke(zombie)).doubleValue();
            why.append(" playerZombieDist=").append(pp == null ? "no-player"
                    : String.format(java.util.Locale.ROOT, "%.1f", Math.hypot(pp[0] - zx0, pp[1] - zy0)));
            Object target = zombie.getClass().getMethod("getTarget").invoke(zombie);
            String targetId = bodyId(target);
            why.append(" target=").append(targetId.isEmpty() ? "none" : targetId);
            if (!targetId.isEmpty()) {
                Object body = bodies.get(targetId);
                if (body == null) why.append(" body=missing");
                else {
                    Object weapon = body.getClass().getMethod("getPrimaryHandItem").invoke(body);
                    why.append(" weapon=").append(weapon == null ? "none" : "present");
                    double bx = ((Number) body.getClass().getMethod("getX").invoke(body)).doubleValue();
                    double by = ((Number) body.getClass().getMethod("getY").invoke(body)).doubleValue();
                    double zx = ((Number) zombie.getClass().getMethod("getX").invoke(zombie)).doubleValue();
                    double zy = ((Number) zombie.getClass().getMethod("getY").invoke(zombie)).doubleValue();
                    why.append(" dist=").append(String.format(java.util.Locale.ROOT, "%.1f", Math.hypot(bx - zx, by - zy)));
                    Object cell = currentCell();
                    var near = zombieSnapshotNear(cell, zx, zy, 40);
                    why.append(" zombiesNear=").append(near.size());
                }
            }
        } catch (Throwable error) { why.append(" probe=").append(error.getClass().getSimpleName()); }
        return "health=" + health + " " + why;
    }

    public String inspect(String id) {
        Object body=bodies.get(id);
        if(body==null) return "id="+id+" body=missing";
        try {
            Object cell=currentCell();Object square=body.getClass().getMethod("getCurrentSquare").invoke(body);
            return "id="+id+" ready="+ready(id)
                    +" registered="+((java.util.Collection<?>)cell.getClass().getMethod("getObjectList").invoke(cell)).contains(body)
                    +" square="+(square!=null)
                    +" squareMember="+(square!=null && ((java.util.Collection<?>)square.getClass().getMethod("getMovingObjects").invoke(square)).contains(body))
                    +" bodyType="+body.getClass().getName()
                    +" model="+body.getClass().getMethod("hasActiveModel").invoke(body)
                    +" render="+body.getClass().getMethod("getDoRender").invoke(body)
                    +" culled="+body.getClass().getMethod("isSceneCulled").invoke(body)
                    +" spriteInvisible="+body.getClass().getMethod("isSpriteInvisible").invoke(body)
                    +" alpha="+body.getClass().getMethod("getAlpha",int.class).invoke(body,0)
                    +" targetAlpha="+body.getClass().getMethod("getTargetAlpha",int.class).invoke(body,0)
                    +" angle="+body.getClass().getMethod("getDirectionAngle").invoke(body)
                    +" anim="+animationDiagnostic(body)
                    +" bodyXYZ="+body.getClass().getMethod("getX").invoke(body)+","+body.getClass().getMethod("getY").invoke(body)+","+body.getClass().getMethod("getZ").invoke(body);
        } catch(Exception error) { return "id="+id+" inspect_error="+error.getClass().getSimpleName(); }
    }

    /**
     * Live animation evidence for a walking/running body: animator state,
     * movement intent, the active clip name and the model's own moving flag.
     * In-game tests call this instead of re-implementing animation checks in
     * Lua, keeping the assertion logic in the Java core.
     */
    public String locomotionSummary(String id) {
        Object body = bodies.get(id);
        if (body == null) return "id=" + id + " body=missing";
        try {
            return "id=" + id + " " + animationDiagnostic(body)
                    + " engineMoving=" + body.getClass().getMethod("isMoving").invoke(body)
                    + " drive=" + locomotionDrives.getOrDefault(id, "not-pulsed");
        } catch (Throwable error) {
            return "id=" + id + " anim=unavailable";
        }
    }

    /**
     * Compact, deterministic snapshot for the visible companions.  This is a
     * diagnostic only: the game loop never allocates it.  Keeping the sample
     * in Java lets a live test identify one stalled companion without hiding
     * it behind the leader's successful animation state.
     */
    public String partyLocomotionSummary() {
        var ids = new java.util.ArrayList<>(bodies.keySet());
        java.util.Collections.sort(ids);
        var result = new StringBuilder();
        for (String id : ids) {
            if (!id.startsWith("debug#")) continue;
            if (result.length() > 0) result.append(" | ");
            result.append(locomotionSummary(id));
        }
        return result.toString();
    }

    /**
     * Read-only compact snapshot for the disposable dev scenario.  This is
     * intentionally outside every update loop and only reads existing maps;
     * diagnostics must never trigger a cell/zombie scan just to explain a
     * blocked window or an old path target.
     */
    public String navigationSummary(OwnNpcLayer layer) {
        if (layer == null) return "dev-navigation=missing-layer";
        var ids = new java.util.ArrayList<>(bodies.keySet());
        java.util.Collections.sort(ids);
        var out = new StringBuilder("dev-navigation bodies=").append(ids.size());
        for (String id : ids) {
            var agent = layer.agent(id);
            if (agent == null) continue;
            var path = pathCache.get(id);
            Object body = bodies.get(id);
            out.append(" | ").append(id)
                    .append(" order=").append(layer.orderOf(id))
                    .append(" body=").append(positionSummary(body))
                    .append(" target=").append(format(agent.targetX())).append(',')
                    .append(format(agent.targetY())).append(',').append(format(layer.targetZ(id)))
                    .append(" path=").append(path == null ? "none" : (path.index() + "/" + path.points().size()))
                    .append(" window=").append(windowAttempts.containsKey(id))
                    .append(" fence=").append(fenceAttempts.containsKey(id))
                    .append(" retry=").append(traversalRetryAt.containsKey(id))
                    .append(" blocked=").append(blockedEdgeCount(id))
                    .append(" drive=").append(locomotionDrives.getOrDefault(id, "not-pulsed"));
        }
        return out.toString();
    }

    private static String positionSummary(Object body) {
        if (body == null) return "missing";
        try {
            return format(((Number) body.getClass().getMethod("getX").invoke(body)).doubleValue()) + ","
                    + format(((Number) body.getClass().getMethod("getY").invoke(body)).doubleValue()) + ","
                    + format(((Number) body.getClass().getMethod("getZ").invoke(body)).doubleValue());
        } catch (Throwable ignored) { return "unavailable"; }
    }

    private int blockedEdgeCount(String id) {
        int count = 0;
        for (String edge : blockedTraversalEdges.keySet()) if (edge.startsWith(id + "|")) count++;
        return count;
    }

    private static String format(double value) {
        return String.format(java.util.Locale.ROOT, "%.2f", value);
    }

    /**
     * Java-owned acceptance predicate for PK-LOCOMOTION-ANIM: the live body
     * must sit in the stock walk/run animator state with the matching Bob
     * clip while the movement intent is published.  Lua only relays the
     * result; no animation parsing happens outside the core.
     */
    public boolean walkClipActive(String id) {
        Object body = bodies.get(id);
        if (body == null) return false;
        try {
            String summary = animationDiagnostic(body);
            boolean moving = java.util.regex.Pattern.compile(",moving=true").matcher(summary).find();
            boolean state = summary.contains("state=movement") || summary.contains("state=run");
            boolean clip = summary.contains("clip=Bob_Walk") || summary.contains("clip=Bob_Run");
            return moving && state && clip;
        } catch (Throwable error) {
            return false;
        }
    }

    /**
     * The engine clip actually being played.  IsoGameCharacter/AnimationPlayer
     * getAnimationClip() returns only the shared-skele debug cache
     * (currentSharedTrackClip), which stays null outside debug builds; the
     * live clip lives in AnimationPlayer.getMultiTrack() tracks.  Pick the
     * non-ragdoll track with the highest blend weight and report its clip
     * name, falling back to the legacy accessor.
     */
    private static String activeClipName(Object player) {
        try {
            var playerApi = ANIMATION_PLAYER_API.get(player.getClass());
            Object multiTrack = invokeCached(playerApi.multiTrack(), player);
            var multiApi = MULTI_TRACK_API.get(multiTrack.getClass());
            int count = ((Number) invokeCached(multiApi.count(), multiTrack)).intValue();
            Object bestTrack = null;
            float bestWeight = -1f;
            for (int i = 0; i < count; i++) {
                Object track = invokeCached(multiApi.trackAt(), multiTrack, i);
                var trackApi = TRACK_API.get(track.getClass());
                if ((Boolean) invokeCached(trackApi.ragdoll(), track)) continue;
                float weight = ((Number) invokeCached(trackApi.blendWeight(), track)).floatValue();
                if (weight > bestWeight) { bestWeight = weight; bestTrack = track; }
            }
            Object clip = bestTrack == null ? null : invokeCached(TRACK_API.get(bestTrack.getClass()).clip(), bestTrack);
            if (clip != null) return clipName(clip);
        } catch (Throwable ignored) { }
        try {
            Object clip = invokeCached(ANIMATION_PLAYER_API.get(player.getClass()).animationClip(), player);
            return clip == null ? "none" : clipName(clip);
        } catch (Throwable ignored) { return "none"; }
    }

    /**
     * Bounded evidence for B42 layer arbitration.  The visible idle handgun
     * track may legitimately coexist with a locomotion track, so the first
     * (highest-weight) clip alone is not enough to diagnose why walk was not
     * rendered.  This is read-only and emitted only by existing diagnostics.
     */
    private static String animationTracks(Object player) {
        try {
            Object multiTrack = invokeCached(ANIMATION_PLAYER_API.get(player.getClass()).multiTrack(), player);
            var multiApi = MULTI_TRACK_API.get(multiTrack.getClass());
            int count = Math.min(12, ((Number) invokeCached(multiApi.count(), multiTrack)).intValue());
            var out = new StringBuilder("[");
            for (int i = 0; i < count; i++) {
                if (i > 0) out.append('|');
                Object track = invokeCached(multiApi.trackAt(), multiTrack, i);
                var trackApi = TRACK_API.get(track.getClass());
                Object clip = invokeCached(trackApi.clip(), track);
                String clipName = clip == null ? "none" : clipName(clip);
                Object name = invokeCached(trackApi.name(), track);
                float weight = ((Number) invokeCached(trackApi.blendWeight(), track)).floatValue();
                int layer = ((Number) invokeCached(trackApi.layer(), track)).intValue();
                out.append(layer).append(':').append(name).append(':').append(clipName)
                        .append('@').append(String.format(java.util.Locale.ROOT, "%.2f", weight));
            }
            return out.append(']').toString();
        } catch (Throwable ignored) { return "[]"; }
    }

    /** Read-only B42 animation probe used to diagnose visual movement safely. */
    private String animationDiagnostic(Object body) {
        try {
            Object animator = body.getClass().getMethod("getAdvancedAnimator").invoke(body);
            String state = animator == null ? "none" : String.valueOf(invokeCached(
                    ANIMATOR_API.get(animator.getClass()).currentState(), animator));
            boolean moving = (boolean) body.getClass().getMethod("isMoving").invoke(body);
            boolean playerMoving = (boolean) body.getClass().getMethod("isPlayerMoving").invoke(body);
            Object player = body.getClass().getMethod("getAnimationPlayer").invoke(body);
            if (player == null) return "state=" + state + ",moving=" + moving
                    + ",playerMoving=" + playerMoving + ",clip=none";
            String clipName = activeClipName(player);
            return "state=" + state + ",moving=" + moving + ",playerMoving=" + playerMoving
                    + ",clip=" + clipName + ",tracks=" + animationTracks(player);
        } catch (Throwable ignored) { return "unavailable"; }
    }

    private static Object currentCell() throws ReflectiveOperationException {
        Class<?> world = Class.forName("zombie.iso.IsoWorld");
        Object value = world.getField("instance").get(null);
        if (value == null) return null;
        try {
            return value.getClass().getField("currentCell").get(value);
        } catch (NoSuchFieldException missing) {
            return value.getClass().getMethod("getCell").invoke(value);
        }
    }

    public String consumeBandage(String id) {
        Object body = bodies.get(id);
        if (body == null) return "no-body";
        try {
            Object inventory = body.getClass().getMethod("getInventory").invoke(body);
            Object items = inventory.getClass().getMethod("getItems").invoke(inventory);
            int size = (int) items.getClass().getMethod("size").invoke(items);
            for (int i = 0; i < size; i++) {
                Object item = items.getClass().getMethod("get", int.class).invoke(items, i);
                if (item == null) continue;
                String type = String.valueOf(item.getClass().getMethod("getFullType").invoke(item));
                if (!type.contains("Bandage")) continue;
                inventory.getClass().getMethod("Remove", Class.forName("zombie.inventory.InventoryItem"))
                        .invoke(inventory, item);
                return "bandaged " + type;
            }
            return "no-bandage";
        } catch (Throwable error) { return "bandage-error=" + error.getClass().getSimpleName(); }
    }

    public String supplyState(String id, OwnNpcLayer layer) {
        Object body = bodies.get(id);
        if (body == null) return "no-body";
        var agent = layer.agent(id);
        if (agent == null) return "no-agent";
        boolean food = false, drink = false;
        try {
            Object inventory = body.getClass().getMethod("getInventory").invoke(body);
            Object items = inventory.getClass().getMethod("getItems").invoke(inventory);
            int size = (int) items.getClass().getMethod("size").invoke(items);
            for (int i = 0; i < size; i++) {
                Object item = items.getClass().getMethod("get", int.class).invoke(items, i);
                if (item == null) continue;
                String category = String.valueOf(item.getClass().getMethod("getCategory").invoke(item));
                String type = String.valueOf(item.getClass().getMethod("getFullType").invoke(item));
                if ("Food".equalsIgnoreCase(category)) food = true;
                if (type.contains("Water") || type.contains("Pop")
                        || "Drink".equalsIgnoreCase(category) || "Water".equalsIgnoreCase(category)
                        || "WaterContainer".equalsIgnoreCase(category)) drink = true;
            }
        } catch (Throwable ignored) { }
        if (agent.state().hunger() >= 0.6 && !food) return layer.supplies(id) > 0 ? "food-from-supplies" : "need-food";
        if (agent.state().thirst() >= 0.6 && !drink) return layer.supplies(id) > 0 ? "water-from-supplies" : "need-water";
        return "ok";
    }

    public String consumeDrink(String id) {
        Object body = bodies.get(id);
        if (body == null) return "no-body";
        try {
            Object inventory = body.getClass().getMethod("getInventory").invoke(body);
            Object items = inventory.getClass().getMethod("getItems").invoke(inventory);
            int size = (int) items.getClass().getMethod("size").invoke(items);
            for (int i = 0; i < size; i++) {
                Object item = items.getClass().getMethod("get", int.class).invoke(items, i);
                if (item == null) continue;
                String category = String.valueOf(item.getClass().getMethod("getCategory").invoke(item));
                String type = String.valueOf(item.getClass().getMethod("getFullType").invoke(item));
                boolean drink = type.contains("Water") || type.contains("Pop")
                        || "Drink".equalsIgnoreCase(category) || "Water".equalsIgnoreCase(category)
                        || "Drinkable".equalsIgnoreCase(category) || "WaterContainer".equalsIgnoreCase(category);
                if (!drink) {
                    try {
                        double thirst = ((Number) item.getClass().getMethod("getThirstChange").invoke(item)).doubleValue();
                        drink = thirst < 0;
                    } catch (Throwable ignored) { }
                }
                if (!drink) continue;
                inventory.getClass().getMethod("Remove", Class.forName("zombie.inventory.InventoryItem"))
                        .invoke(inventory, item);
                return "drank " + type;
            }
            return "no-drink";
        } catch (Throwable error) { return "drink-error=" + error.getClass().getSimpleName(); }
    }

    public String consumeFood(String id) {
        Object body = bodies.get(id);
        if (body == null) return "no-body";
        try {
            Object inventory = body.getClass().getMethod("getInventory").invoke(body);
            Object items = inventory.getClass().getMethod("getItems").invoke(inventory);
            int size = (int) items.getClass().getMethod("size").invoke(items);
            for (int i = 0; i < size; i++) {
                Object item = items.getClass().getMethod("get", int.class).invoke(items, i);
                if (item == null) continue;
                String category = String.valueOf(item.getClass().getMethod("getCategory").invoke(item));
                if (!"Food".equalsIgnoreCase(category)) continue;
                String type = String.valueOf(item.getClass().getMethod("getFullType").invoke(item));
                inventory.getClass().getMethod("Remove", Class.forName("zombie.inventory.InventoryItem"))
                        .invoke(inventory, item);
                return "ate " + type;
            }
            return "no-food";
        } catch (Throwable error) { return "eat-error=" + error.getClass().getSimpleName(); }
    }

    public String inventorySummary(String id) {
        Object body = bodies.get(id);
        if (body == null) return "";
        try {
            Object inventory = body.getClass().getMethod("getInventory").invoke(body);
            Object items = inventory.getClass().getMethod("getItems").invoke(inventory);
            int size = (int) items.getClass().getMethod("size").invoke(items);
            var counts = new java.util.LinkedHashMap<String, Integer>();
            for (int i = 0; i < size && counts.size() < 16; i++) {
                Object item = items.getClass().getMethod("get", int.class).invoke(items, i);
                if (item == null) continue;
                String type = String.valueOf(item.getClass().getMethod("getFullType").invoke(item));
                counts.merge(type, 1, Integer::sum);
            }
            var out = new StringBuilder();
            counts.forEach((type, count) -> out.append(type).append('x').append(count).append(';'));
            return out.toString();
        } catch (Throwable error) { return ""; }
    }

    public int armedCount() {
        int armed = 0;
        for (var id : bodies.keySet()) {
            try {
                Object item = bodies.get(id).getClass().getMethod("getPrimaryHandItem").invoke(bodies.get(id));
                if (item != null) armed++;
            } catch (Throwable ignored) { }
        }
        return armed;
    }

    public void restoreEquipment(String text) {
        if (text == null || text.isBlank()) return;
        for (String row : text.split(";")) {
            int eq = row.indexOf('=');
            if (eq <= 0 || eq + 3 > row.length()) continue;
            String id = row.substring(0, eq);
            String marker = row.substring(eq + 1, eq + 3);
            String type = row.substring(eq + 3);
            if (!"P:".equals(marker) && !"H:".equals(marker)) continue;
            pendingEquipment.put(id, marker + type);
            Object body = bodies.get(id);
            if (body != null) applyEquipment(body, marker + type);
        }
    }

    public String lastWeapon(String id) { return lastWeapon.getOrDefault(id, ""); }

    private void autoCare(String id, Object body, OwnNpcLayer layer) {
        long now = System.currentTimeMillis();
        if (now - lastCare.getOrDefault(id, 0L) < 30000L) return;
        try {
            float health = ((Number) body.getClass().getMethod("getHealth").invoke(body)).floatValue();
            if (health < 0.35f) layer.addWounded(1);
            if (health < 0.6f) {
                String healed = layer.healWounded();
                if (healed.startsWith("healed")) {
                    layer.heal(id, 0.5);
                    lastCare.put(id, now);
                }
            }
        } catch (Throwable ignored) { }
    }

    public String weaponSlots(String id) {
        Object body = bodies.get(id);
        if (body == null) return "no-body";
        StringBuilder out = new StringBuilder();
        try {
            try { body.getClass().getMethod("initAttachedItems", String.class).invoke(body, "Human"); }
            catch (Throwable ignored) { }
            Object attached = body.getClass().getMethod("getAttachedItems").invoke(body);
            if (attached != null) {
                var get = attached.getClass().getMethod("getItem", String.class);
                for (String location : new String[]{"Belt", "belt", "Back", "back"}) {
                    Object item = get.invoke(attached, location);
                    if (item == null) continue;
                    String label = "belt".equals(location) ? "Belt" : "back".equals(location) ? "Back" : location;
                    if (out.indexOf(label + "=") >= 0) continue;
                    out.append(label).append('=')
                            .append(item.getClass().getMethod("getFullType").invoke(item)).append(';');
                }
            }
        } catch (Throwable ignored) { }
        try {
            Class<?> locationType = Class.forName("zombie.scripting.objects.ItemBodyLocation");
            var getWorn = body.getClass().getMethod("getWornItem", locationType);
            for (String location : new String[]{"Belt", "Back"}) {
                if (out.indexOf(location + "=") >= 0) continue;
                Object bodyLocation = locationType.getField(location.toUpperCase(java.util.Locale.ROOT)).get(null);
                Object item = getWorn.invoke(body, bodyLocation);
                if (item != null) out.append(location).append('=')
                        .append(item.getClass().getMethod("getFullType").invoke(item)).append(';');
            }
        } catch (Throwable ignored) { }
        if (out.length() == 0) {
            try {
                Object inventory = body.getClass().getMethod("getInventory").invoke(body);
                attachWeaponSlots(body, inventory);
                try {
                    Object attached2 = body.getClass().getMethod("getAttachedItems").invoke(body);
                    if (attached2 != null) {
                        var get2 = attached2.getClass().getMethod("getItem", String.class);
                        for (String location : new String[]{"Belt", "belt", "Back", "back"}) {
                            Object item = get2.invoke(attached2, location);
                            if (item == null) continue;
                            String label = "belt".equals(location) ? "Belt" : "back".equals(location) ? "Back" : location;
                            if (out.indexOf(label + "=") >= 0) continue;
                            out.append(label).append('=')
                                    .append(item.getClass().getMethod("getFullType").invoke(item)).append(';');
                        }
                    }
                } catch (Throwable ignored) { }
                Object items = inventory.getClass().getMethod("getItems").invoke(inventory);
                int size = (int) items.getClass().getMethod("size").invoke(items);
                for (int i = 0; i < size; i++) {
                    Object item = items.getClass().getMethod("get", int.class).invoke(items, i);
                    if (item == null) continue;
                    try {
                        String slot = String.valueOf(item.getClass().getMethod("getAttachedSlotType").invoke(item));
                        if ("Belt".equals(slot) || "Back".equals(slot)) {
                            out.append(slot).append('=')
                                    .append(item.getClass().getMethod("getFullType").invoke(item)).append(';');
                        }
                    } catch (Throwable ignored) { }
                }
            } catch (Throwable ignored) { }
        }
        if (out.length() == 0) {
            try {
                Object hand = body.getClass().getMethod("getPrimaryHandItem").invoke(body);
                if (hand != null) {
                    String full = String.valueOf(hand.getClass().getMethod("getFullType").invoke(hand));
                    boolean ranged = full.contains("Pistol") || full.contains("Rifle") || full.contains("Shotgun");
                    String location = ranged ? "Back" : "Belt";
                    if (attachWeaponItem(body, hand, location)) {
                        out.append(location).append('=').append(full).append(';');
                    }
                }
            } catch (Throwable ignored) { }
        }
        return out.length() == 0 ? "none" : out.toString();
    }

    private boolean attachWeaponItem(Object body, Object item, String location) {
        if (body == null || item == null) return false;
        try {
            try { body.getClass().getMethod("initAttachedItems", String.class).invoke(body, "Human"); }
            catch (Throwable ignored) { }
            Object attached = body.getClass().getMethod("getAttachedItems").invoke(body);
            if (attached != null) {
                attached.getClass().getMethod("setItem", String.class,
                        Class.forName("zombie.inventory.InventoryItem")).invoke(attached, location, item);
                return true;
            }
        } catch (Throwable ignored) { }
        try {
            Class<?> locationType = Class.forName("zombie.scripting.objects.ItemBodyLocation");
            Object bodyLocation = locationType.getField(location.toUpperCase(java.util.Locale.ROOT)).get(null);
            body.getClass().getMethod("setWornItem", locationType,
                    Class.forName("zombie.inventory.InventoryItem")).invoke(body, bodyLocation, item);
            return true;
        } catch (Throwable ignored) { }
        try {
            item.getClass().getMethod("setAttachedSlotType", String.class).invoke(item, location);
            item.getClass().getMethod("setAttachedToModel", boolean.class).invoke(item, true);
            return true;
        } catch (Throwable ignored) { }
        return false;
    }

    private void attachWeaponSlots(Object body, Object inventory) {
        try {
            Object items = inventory.getClass().getMethod("getItems").invoke(inventory);
            int size = (int) items.getClass().getMethod("size").invoke(items);
            try { body.getClass().getMethod("initAttachedItems", String.class).invoke(body, "Human"); }
            catch (Throwable ignored) { }
            Object attached = body.getClass().getMethod("getAttachedItems").invoke(body);
            java.lang.reflect.Method set = null;
            if (attached != null) {
                try {
                    set = attached.getClass().getMethod("setItem", String.class,
                            Class.forName("zombie.inventory.InventoryItem"));
                } catch (Throwable ignored) { }
            }
            boolean belt = false, back = false;
            for (int i = 0; i < size && (!belt || !back); i++) {
                Object item = items.getClass().getMethod("get", int.class).invoke(items, i);
                if (item == null) continue;
                String full = String.valueOf(item.getClass().getMethod("getFullType").invoke(item));
                String category = String.valueOf(item.getClass().getMethod("getCategory").invoke(item));
                if (!"Weapon".equalsIgnoreCase(category) && !full.contains("Pistol")
                        && !full.contains("Rifle") && !full.contains("Shotgun")
                        && !full.contains("BaseballBat") && !full.contains("Axe")
                        && !full.contains("Knife") && !full.contains("Machete")
                        && !full.contains("Spear")) continue;
                boolean ranged = full.contains("Pistol") || full.contains("Rifle") || full.contains("Shotgun");
                String location = ranged ? "Back" : "Belt";
                if ((ranged && back) || (!ranged && belt)) continue;
                boolean attachedOk = false;
                if (set != null) {
                    try {
                        set.invoke(attached, location, item);
                        attachedOk = true;
                    } catch (Throwable ignored) { }
                }
                if (!attachedOk) {
                    try {
                        Class<?> locationType = Class.forName("zombie.scripting.objects.ItemBodyLocation");
                        Object bodyLocation = locationType.getField(location.toUpperCase(java.util.Locale.ROOT)).get(null);
                        body.getClass().getMethod("setWornItem", locationType,
                                Class.forName("zombie.inventory.InventoryItem")).invoke(body, bodyLocation, item);
                        attachedOk = true;
                    } catch (Throwable ignored) { }
                }
                if (!attachedOk) {
                    try {
                        item.getClass().getMethod("setAttachedSlotType", String.class).invoke(item, location);
                        item.getClass().getMethod("setAttachedToModel", boolean.class).invoke(item, true);
                        attachedOk = true;
                    } catch (Throwable ignored) { }
                }
                if (attachedOk) {
                    if (ranged) back = true; else belt = true;
                    System.out.println("[PersonalKnox] Own body weapon slot " + location + "=" + full);
                }
            }
        } catch (Throwable ignored) { }
    }

    private void rememberWeapon(String id, Object body) {
        try {
            Object item = body.getClass().getMethod("getPrimaryHandItem").invoke(body);
            if (item != null) lastWeapon.put(id, String.valueOf(item.getClass().getMethod("getFullType").invoke(item)));
        } catch (Throwable ignored) { }
    }

    private void applyEquipment(Object body, String value) {
        try {
            String marker = value.substring(0, 2);
            String type = value.substring(2);
            Object inventory = body.getClass().getMethod("getInventory").invoke(body);
            Object items = inventory.getClass().getMethod("getItems").invoke(inventory);
            int size = (int) items.getClass().getMethod("size").invoke(items);
            for (int i = 0; i < size; i++) {
                Object item = items.getClass().getMethod("get", int.class).invoke(items, i);
                if (item == null) continue;
                if (!type.equals(String.valueOf(item.getClass().getMethod("getFullType").invoke(item)))) continue;
                if ("P:".equals(marker)) {
                    body.getClass().getMethod("setPrimaryHandItem", Class.forName("zombie.inventory.InventoryItem"))
                            .invoke(body, item);
                } else {
                    body.getClass().getMethod("setPrimaryHandItem", Class.forName("zombie.inventory.InventoryItem"))
                            .invoke(body, new Object[]{null});
                }
                return;
            }
        } catch (Throwable ignored) { }
    }

    public String equipmentSnapshot() {
        var out = new StringBuilder();
        for (var entry : bodies.entrySet()) {
            try {
                Object item = entry.getValue().getClass().getMethod("getPrimaryHandItem").invoke(entry.getValue());
                if (item != null) {
                    out.append(entry.getKey()).append("=P:")
                            .append(item.getClass().getMethod("getFullType").invoke(item)).append(';');
                } else {
                    String holster = holstered.get(entry.getKey());
                    if (holster != null) out.append(entry.getKey()).append("=H:").append(holster).append(';');
                }
            } catch (Throwable ignored) { }
        }
        return out.toString();
    }

    public String autoWeapon(String id, boolean threat) {
        return threat ? draw(id) : holster(id);
    }

    public String holster(String id) {
        Object body = bodies.get(id);
        if (body == null) return "no-body";
        try {
            Object item = body.getClass().getMethod("getPrimaryHandItem").invoke(body);
            if (item == null) return "no-weapon";
            String type = String.valueOf(item.getClass().getMethod("getFullType").invoke(item));
            holstered.put(id, type);
            body.getClass().getMethod("setPrimaryHandItem", Class.forName("zombie.inventory.InventoryItem"))
                    .invoke(body, new Object[]{null});
            return "holstered " + type;
        } catch (Throwable error) { return "holster-error=" + error.getClass().getSimpleName(); }
    }

    public String draw(String id) {
        Object body = bodies.get(id);
        if (body == null) return "no-body";
        String type = holstered.get(id);
        if (type == null) return "no-holstered";
        try {
            Object inventory = body.getClass().getMethod("getInventory").invoke(body);
            Object items = inventory.getClass().getMethod("getItems").invoke(inventory);
            int size = (int) items.getClass().getMethod("size").invoke(items);
            for (int i = 0; i < size; i++) {
                Object item = items.getClass().getMethod("get", int.class).invoke(items, i);
                if (item == null) continue;
                if (!type.equals(String.valueOf(item.getClass().getMethod("getFullType").invoke(item)))) continue;
                body.getClass().getMethod("setPrimaryHandItem", Class.forName("zombie.inventory.InventoryItem"))
                        .invoke(body, item);
                holstered.remove(id);
                return "drawn " + type;
            }
            return "no-item-in-inventory";
        } catch (Throwable error) { return "draw-error=" + error.getClass().getSimpleName(); }
    }

    public String giveClothingFromPlayer(String id, Object player) {
        Object body = bodies.get(id);
        if (body == null || player == null) return "no-body";
        try {
            Object from = player.getClass().getMethod("getInventory").invoke(player);
            Object items = from.getClass().getMethod("getItems").invoke(from);
            int size = (int) items.getClass().getMethod("size").invoke(items);
            for (int i = 0; i < size; i++) {
                Object item = items.getClass().getMethod("get", int.class).invoke(items, i);
                if (item == null) continue;
                Object location = item.getClass().getMethod("getBodyLocation").invoke(item);
                if (location == null) location = item.getClass().getMethod("canBeEquipped").invoke(item);
                if (location == null) continue;
                Object inventory = body.getClass().getMethod("getInventory").invoke(body);
                Object added = inventory.getClass().getMethod("AddItem",
                        Class.forName("zombie.inventory.InventoryItem")).invoke(inventory, item);
                if (added == null) return "inventory-full";
                from.getClass().getMethod("Remove", Class.forName("zombie.inventory.InventoryItem"))
                        .invoke(from, item);
                body.getClass().getMethod("setWornItem", Class.forName("zombie.scripting.objects.ItemBodyLocation"),
                                Class.forName("zombie.inventory.InventoryItem"))
                        .invoke(body, location, added);
                return "wore " + added.getClass().getMethod("getFullType").invoke(added);
            }
            return "no-clothing";
        } catch (Throwable error) { return "wear-error=" + error.getClass().getSimpleName(); }
    }

    public String giveItemFromPlayer(String id, Object player, String type) {
        Object body = bodies.get(id);
        if (body == null || player == null || type == null) return "no-body";
        try {
            Object from = player.getClass().getMethod("getInventory").invoke(player);
            Object items = from.getClass().getMethod("getItems").invoke(from);
            int size = (int) items.getClass().getMethod("size").invoke(items);
            for (int i = 0; i < size; i++) {
                Object item = items.getClass().getMethod("get", int.class).invoke(items, i);
                if (item == null) continue;
                String full = String.valueOf(item.getClass().getMethod("getFullType").invoke(item));
                if (!type.equalsIgnoreCase(full)) continue;
                Object inventory = body.getClass().getMethod("getInventory").invoke(body);
                Object added = inventory.getClass().getMethod("AddItem",
                        Class.forName("zombie.inventory.InventoryItem")).invoke(inventory, item);
                if (added == null) return "inventory-full";
                from.getClass().getMethod("Remove", Class.forName("zombie.inventory.InventoryItem"))
                        .invoke(from, item);
                String category = String.valueOf(added.getClass().getMethod("getCategory").invoke(added));
                if ("Weapon".equalsIgnoreCase(category)) {
                    body.getClass().getMethod("setPrimaryHandItem", Class.forName("zombie.inventory.InventoryItem"))
                            .invoke(body, added);
                }
                return "gave " + full;
            }
            return "no-item";
        } catch (Throwable error) { return "give-error=" + error.getClass().getSimpleName(); }
    }

    public String giveWeaponFromPlayer(String id, Object player) {
        Object body = bodies.get(id);
        if (body == null || player == null) return "no-body";
        try {
            Object from = player.getClass().getMethod("getInventory").invoke(player);
            Object items = from.getClass().getMethod("getItems").invoke(from);
            int size = (int) items.getClass().getMethod("size").invoke(items);
            Object chosen = null;
            for (int i = 0; i < size; i++) {
                Object item = items.getClass().getMethod("get", int.class).invoke(items, i);
                if (item == null) continue;
                String category = String.valueOf(item.getClass().getMethod("getCategory").invoke(item));
                String fullType = String.valueOf(item.getClass().getMethod("getFullType").invoke(item));
                if (fullType.contains("Pistol") || fullType.contains("Rifle") || fullType.contains("Shotgun")) {
                    chosen = item;
                    break;
                }
                if (chosen == null && "Weapon".equalsIgnoreCase(category)) chosen = item;
            }
            if (chosen == null) return "no-weapon-in-player";
            Object inventory = body.getClass().getMethod("getInventory").invoke(body);
            Object added = inventory.getClass().getMethod("AddItem",
                    Class.forName("zombie.inventory.InventoryItem")).invoke(inventory, chosen);
            if (added == null) return "inventory-full";
            body.getClass().getMethod("setPrimaryHandItem", Class.forName("zombie.inventory.InventoryItem"))
                    .invoke(body, added);
            from.getClass().getMethod("Remove", Class.forName("zombie.inventory.InventoryItem"))
                    .invoke(from, chosen);
            return String.valueOf(added.getClass().getMethod("getFullType").invoke(added));
        } catch (Throwable error) { return "give-error=" + error.getClass().getSimpleName(); }
    }

    public String autoEquip(String id) {
        Object body = bodies.get(id);
        if (body == null) return "no-body";
        try {
            Object inventory = body.getClass().getMethod("getInventory").invoke(body);
            Object items = inventory.getClass().getMethod("getItems").invoke(inventory);
            int size = (int) items.getClass().getMethod("size").invoke(items);
            Object best = null;
            int bestScore = -1;
            for (int i = 0; i < size; i++) {
                Object item = items.getClass().getMethod("get", int.class).invoke(items, i);
                if (item == null) continue;
                String category = String.valueOf(item.getClass().getMethod("getCategory").invoke(item));
                if (!"Weapon".equalsIgnoreCase(category)) continue;
                int condition = ((Number) item.getClass().getMethod("getCondition").invoke(item)).intValue();
                int ammo = 0;
                try { ammo = ((Number) item.getClass().getMethod("getCurrentAmmoCount").invoke(item)).intValue(); }
                catch (Throwable ignored) { }
                int score = condition + ammo * 10;
                if (score > bestScore) { bestScore = score; best = item; }
            }
            if (best == null) return "no-weapon";
            body.getClass().getMethod("setPrimaryHandItem", Class.forName("zombie.inventory.InventoryItem"))
                    .invoke(body, best);
            return String.valueOf(best.getClass().getMethod("getFullType").invoke(best));
        } catch (Throwable error) { return "equip-error=" + error.getClass().getSimpleName(); }
    }

    public void setFactionChances(int ranged, int melee) {
        factionRangedChance = Math.max(0, Math.min(100, ranged));
        factionMeleeChance = Math.max(0, Math.min(100 - factionRangedChance, melee));
    }

    public String factionChances() { return factionRangedChance + "/" + factionMeleeChance; }

    public String factionKitRoll(String faction, int roll) {
        var kit = OwnNpcFactionKit.kit(faction, factionRangedChance, factionMeleeChance, roll);
        return "weapon=" + kit.weapon() + " accessory=" + kit.accessory();
    }

    public String startingWeapon() { return startingWeapon; }

    public void setStartingWeapon(String type) {
        String value = type == null ? "" : type.toLowerCase(java.util.Locale.ROOT);
        startingWeapon = switch (value) {
            case "firearm", "gun", "pistol" -> "firearm";
            case "none", "unarmed" -> "none";
            default -> "melee";
        };
    }

    public NpcIdentity identity(String id) { return id == null ? null : identities.get(id); }

    public String bodyId(Object body) {
        if (body == null) return "";
        for (var entry : bodies.entrySet()) if (entry.getValue() == body) return entry.getKey();
        return "";
    }

    /** Java-side resolve for harvest menus: our body, a Knox wrapper's body, or null. */
    public Object npcBody(Object npc) {
        if (npc == null) return null;
        if (bodyId(npc) != null && !bodyId(npc).isEmpty()) return npc;
        try {
            var method = npc.getClass().getMethod("getWorldObject");
            Object body = method.invoke(npc);
            return body != null && !bodyId(body).isEmpty() ? body : body;
        } catch (Throwable ignored) { }
        return null;
    }

    /** Safe Lua-side identity key: never lets a missing Java method abort a Lua pcall. */
    public String npcKey(Object npc) {
        if (npc == null) return "none";
        String id = bodyId(npc);
        if (!id.isEmpty()) return id;
        try {
            var method = npc.getClass().getMethod("getId");
            Object value = method.invoke(npc);
            if (value != null && !String.valueOf(value).isEmpty()) return String.valueOf(value);
        } catch (Throwable ignored) { }
        try {
            var method = npc.getClass().getMethod("getUsername");
            Object value = method.invoke(npc);
            if (value != null && !String.valueOf(value).isEmpty()) return String.valueOf(value);
        } catch (Throwable ignored) { }
        return npc.getClass().getSimpleName();
    }

    public Object nearestBody(double x, double y, double z, double radius) {
        Object best = null;
        double bestDistance = radius * radius;
        try {
            for (var body : bodies.values()) {
                double bx = ((Number) body.getClass().getMethod("getX").invoke(body)).doubleValue();
                double by = ((Number) body.getClass().getMethod("getY").invoke(body)).doubleValue();
                double bz = ((Number) body.getClass().getMethod("getZ").invoke(body)).doubleValue();
                if (Math.abs(bz - z) > 0.6) continue;
                double dx = bx - x, dy = by - y;
                double distance = dx * dx + dy * dy;
                if (distance < bestDistance) { best = body; bestDistance = distance; }
            }
        } catch (Throwable ignored) { }
        return best;
    }

    /** Finds the nearest live body that has not reached the local zombie cap. */
    private Object nearestBodyWithCapacity(double x, double y, double z, double radius,
                                           java.util.IdentityHashMap<Object, Integer> targeterCounts,
                                           int targeterCap) {
        Object best = null;
        double bestDistance = radius * radius;
        try {
            for (var body : bodies.values()) {
                if (targeterCounts.getOrDefault(body, 0) >= targeterCap) continue;
                try {
                    if ((boolean) body.getClass().getMethod("isDead").invoke(body)) continue;
                } catch (NoSuchMethodException ignored) { }
                double bx = ((Number) body.getClass().getMethod("getX").invoke(body)).doubleValue();
                double by = ((Number) body.getClass().getMethod("getY").invoke(body)).doubleValue();
                double bz = ((Number) body.getClass().getMethod("getZ").invoke(body)).doubleValue();
                if (Math.abs(bz - z) > 0.6) continue;
                double dx = bx - x, dy = by - y;
                double distance = dx * dx + dy * dy;
                if (distance < bestDistance) { best = body; bestDistance = distance; }
            }
        } catch (Throwable ignored) { }
        return best;
    }

    /** Runs once per NPC runtime cycle, not once per zombie frame from Lua. */
    public int retargetZombies(boolean enabled) {
        if (!enabled) return 0;
        long now = System.currentTimeMillis();
        if (now - lastZombieAggro < 500L) return 0;
        lastZombieAggro = now;
        int changed = 0;
        var alertedIds = new HashSet<String>();
        try {
            Object cell = currentCell();
            double[] player = playerPosition();
            if (cell == null || player == null || bodies.isEmpty()) return 0;
            Object playerBody = Class.forName("zombie.characters.IsoPlayer").getMethod("getInstance").invoke(null);
            var nearbyZombies = zombieSnapshotNear(cell, player[0], player[1], 40);
            var targeterCounts = new java.util.IdentityHashMap<Object, Integer>();
            for (var entry : nearbyZombies) {
                Object existing = entry[0].getClass().getMethod("getTarget").invoke(entry[0]);
                if (existing != null) targeterCounts.merge(existing, 1, Integer::sum);
            }
            int total = nearbyZombies.size();
            int process = Math.min(total, ZOMBIE_AGGRO_BUDGET);
            int start = total == 0 ? 0 : Math.floorMod(zombieAggroCursor, total);
            for (int offset = 0; offset < process; offset++) {
                var entry = nearbyZombies.get((start + offset) % total);
                Object zombie = entry[0];
                double zx = (double) entry[1], zy = (double) entry[2];
                double zz = ((Number) zombie.getClass().getMethod("getZ").invoke(zombie)).doubleValue();
                Object target = zombie.getClass().getMethod("getTarget").invoke(zombie);
                Object candidate = nearestBodyWithCapacity(zx, zy, zz, 12, targeterCounts, ZOMBIE_TARGETER_CAP);
                double ownDistance = candidate == null ? 1_000_000_000d : Math.hypot(
                        ((Number) candidate.getClass().getMethod("getX").invoke(candidate)).doubleValue() - zx,
                        ((Number) candidate.getClass().getMethod("getY").invoke(candidate)).doubleValue() - zy);
                double playerDistance = Math.hypot(player[0] - zx, player[1] - zy);
                boolean currentOwn = !bodyId(target).isEmpty();
                boolean currentPlayer = target == playerBody;
                boolean currentOther = target != null && target != playerBody && !currentOwn;
                int playerTargeters = targeterCounts.getOrDefault(playerBody, 0);
                int ownTargeters = candidate == null ? ZOMBIE_TARGETER_CAP : targeterCounts.getOrDefault(candidate, 0);
                var choice = ZombieTargetPolicy.choose(currentOwn, currentPlayer, currentOther, playerDistance, ownDistance,
                        playerTargeters, ownTargeters, 12, 16, ZOMBIE_TARGETER_CAP);
                if (currentOwn && choice == ZombieTargetPolicy.Choice.KEEP) alertedIds.add(bodyId(target));
                Object next = choice == ZombieTargetPolicy.Choice.OWN_NPC ? candidate
                        : choice == ZombieTargetPolicy.Choice.PLAYER ? playerBody : null;
                if (next == null || next == target || choice == ZombieTargetPolicy.Choice.KEEP) continue;
                ZombieAssignment recent = zombieAssignments.get(zombie);
                // Do not reset the engine path every 500 ms if a transient
                // state has briefly replaced getTarget(). The enemy keeps its
                // B42 route for two seconds, then can be reconsidered.
                if (recent != null && recent.target() == next && now - recent.assignedNanos() < 2_000L) {
                    if (choice == ZombieTargetPolicy.Choice.OWN_NPC) alertedIds.add(bodyId(candidate));
                    continue;
                }
                zombie.getClass().getMethod("setTarget", Class.forName("zombie.iso.IsoMovingObject")).invoke(zombie, next);
                zombie.getClass().getMethod("pathToCharacter", Class.forName("zombie.characters.IsoGameCharacter")).invoke(zombie, next);
                zombieAssignments.put(zombie, new ZombieAssignment(next, now));
                if (target != null) targeterCounts.merge(target, -1, Integer::sum);
                targeterCounts.merge(next, 1, Integer::sum);
                changed++;
                if (choice == ZombieTargetPolicy.Choice.OWN_NPC) alertedIds.add(bodyId(candidate));
            }
            if (total > 0) zombieAggroCursor = (start + process) % total;
            zombieAssignments.entrySet().removeIf(entry -> now - entry.getValue().assignedNanos() > 10_000L);
        } catch (Throwable error) {
            System.out.println("[PersonalKnox][zombie-aggro] error=" + error.getClass().getSimpleName());
        }
        for (var id : alertedIds) raiseAlert(id, now);
        if (changed > 0) System.out.println("[PersonalKnox][zombie-aggro] retargeted=" + changed
                + " budget=" + ZOMBIE_AGGRO_BUDGET);
        return changed;
    }

    public boolean markZombieThreat(Object zombie) {
        if (zombie == null) return false;
        try {
            Object target = zombie.getClass().getMethod("getTarget").invoke(zombie);
            String id = bodyId(target);
            if (id.isEmpty()) return false;
            raiseAlert(id, System.currentTimeMillis());
            return true;
        } catch (Throwable ignored) { return false; }
    }

    private void raiseAlert(String id, long now) {
        if (id == null || id.isBlank()) return;
        alertUntil.put(id, now + 8_000L);
        long cooldown = NpcAlertPolicy.speechCooldownMillis(alertChatterFrequency);
        Long previous = lastAlertSpeech.get(id);
        if (cooldown == Long.MAX_VALUE || (previous != null && now - previous < cooldown)) return;
        lastAlertSpeech.put(id, now);
        String phrase = OwnNpcAlert.phrase(java.util.concurrent.ThreadLocalRandom.current().nextInt());
        speak(id, phrase);
        System.out.println("[PersonalKnox][own-alert] source=" + id + " phrase=" + phrase);
    }

    private boolean alerted(String id, Object body, long now) {
        Long own = alertUntil.get(id);
        if (own != null && own > now) return true;
        try {
            double x = ((Number) body.getClass().getMethod("getX").invoke(body)).doubleValue();
            double y = ((Number) body.getClass().getMethod("getY").invoke(body)).doubleValue();
            for (var entry : alertUntil.entrySet()) {
                if (entry.getValue() <= now || entry.getKey().equals(id)) continue;
                Object source = bodies.get(entry.getKey());
                if (source == null) continue;
                double sx = ((Number) source.getClass().getMethod("getX").invoke(source)).doubleValue();
                double sy = ((Number) source.getClass().getMethod("getY").invoke(source)).doubleValue();
                if (NpcAlertPolicy.hears(Math.hypot(x - sx, y - sy), 12)) return true;
            }
        } catch (Throwable ignored) { }
        return false;
    }

    /** Uses the already-bounded zombie snapshot; never performs a new world scan. */
    private boolean combatRelevant(OwnNpcLayer layer, OwnNpcAgent agent, Object body,
                                   java.util.List<Object[]> zombies, double[] playerPos, long now) {
        boolean alert = alerted(agent.id(), body, now);
        try {
            double bx = ((Number) body.getClass().getMethod("getX").invoke(body)).doubleValue();
            double by = ((Number) body.getClass().getMethod("getY").invoke(body)).doubleValue();
            double npcToZombie = Double.POSITIVE_INFINITY;
            double playerToZombie = Double.POSITIVE_INFINITY;
            if (zombies != null) for (var zombie : zombies) {
                npcToZombie = Math.min(npcToZombie, Math.hypot((double) zombie[1] - bx, (double) zombie[2] - by));
                if (playerPos != null)
                    playerToZombie = Math.min(playerToZombie,
                            Math.hypot((double) zombie[1] - playerPos[0], (double) zombie[2] - playerPos[1]));
            }
            // No zombie in the current snapshot: preserve only an explicit alert.
            if (!Double.isFinite(npcToZombie)) return alert;
            double npcToPlayer = playerPos == null ? Double.POSITIVE_INFINITY
                    : Math.hypot(bx - playerPos[0], by - playerPos[1]);
            return OwnNpcCombatAwareness.engage(alert, layer.orderOf(agent.id()), npcToZombie,
                    Double.isFinite(playerToZombie) ? playerToZombie : Double.MAX_VALUE,
                    Double.isFinite(npcToPlayer) ? npcToPlayer : Double.MAX_VALUE);
        } catch (Throwable ignored) { return alert; }
    }

    public String identitySummary(String id) {
        var value = identity(id);
        return value == null ? "" : value.summary();
    }

    public int persistIdentities() {
        int count = 0;
        for (var entry : identities.entrySet()) {
            try {
                personal.knox.db.ModDatabase.getInstance().putData("identity", entry.getKey(), entry.getValue().csv());
                count++;
            } catch (Throwable ignored) { }
        }
        return count;
    }

    public int loadIdentities() {
        int count = 0;
        try {
            for (var entry : personal.knox.db.ModDatabase.getInstance().allData("identity").entrySet()) {
                try {
                    identities.put(entry.getKey(), NpcIdentity.parse(entry.getValue()));
                    count++;
                } catch (IllegalArgumentException ignored) { }
            }
        } catch (Throwable ignored) { }
        return count;
    }

    public String identitySnapshot() {
        var text = new StringBuilder();
        for (var entry : new java.util.TreeMap<>(identities).entrySet()) {
            text.append(entry.getKey()).append('|').append(entry.getValue().csv()).append('\n');
        }
        return text.toString();
    }

    public int restoreIdentities(String snapshot) {
        if (snapshot == null || snapshot.isBlank()) return 0;
        int restored = 0;
        for (var line : snapshot.split("\\R")) {
            int split = line.indexOf('|');
            if (split <= 0 || split == line.length() - 1) continue;
            try {
                identities.put(line.substring(0, split), NpcIdentity.parse(line.substring(split + 1)));
                restored++;
            } catch (IllegalArgumentException ignored) { }
        }
        return restored;
    }

    private static String professionConstant(String key) {
        return switch (key) {
            case "doctor" -> "DOCTOR";
            case "carpenter" -> "CARPENTER";
            case "farmer" -> "FARMER";
            case "mechanic" -> "MECHANICS";
            case "police" -> "POLICE_OFFICER";
            case "veteran" -> "VETERAN";
            case "chef" -> "CHEF";
            case "fisher" -> "FISHERMAN";
            case "guard" -> "SECURITY_GUARD";
            default -> "UNEMPLOYED";
        };
    }

    private static void applyIdentity(Object desc, NpcIdentity identity) {
        try {
            desc.getClass().getMethod("setForename", String.class).invoke(desc, identity.forename());
            desc.getClass().getMethod("setSurname", String.class).invoke(desc, identity.surname());
            desc.getClass().getMethod("setFemale", boolean.class).invoke(desc, "female".equals(identity.gender()));
            Class<?> professionClass = Class.forName("zombie.scripting.objects.CharacterProfession");
            Object profession = professionClass.getField(professionConstant(identity.professionKey())).get(null);
            desc.getClass().getMethod("setCharacterProfession", professionClass).invoke(desc, profession);
            Class<?> definitionClass = Class.forName("zombie.characters.professions.CharacterProfessionDefinition");
            Object definition = definitionClass.getMethod("getCharacterProfessionDefinition", professionClass)
                    .invoke(null, profession);
            if (definition != null) {
                desc.getClass().getMethod("setProfessionSkills", definitionClass).invoke(desc, definition);
            }
        } catch (Throwable ignored) { }
    }

    private static void applySkills(Object body, NpcIdentity identity) {
        try {
            Object xp = body.getClass().getMethod("getXp").invoke(body);
            Class<?> perkClass = Class.forName("zombie.characters.skills.PerkFactory$Perk");
            Class<?> factory = Class.forName("zombie.characters.skills.PerkFactory");
            var lookup = factory.getMethod("getPerkFromName", String.class);
            var setter = xp.getClass().getMethod("setXPToLevel", perkClass, int.class);
            for (var entry : identity.skills().entrySet()) {
                Object perk = lookup.invoke(null, entry.getKey());
                if (perk != null) setter.invoke(xp, perk, entry.getValue());
            }
        } catch (Throwable ignored) { }
    }

    private Object create(Object cell, String id, double x, double y, double z, String faction) throws Exception {
        Class<?> squareClass=Class.forName("zombie.iso.IsoGridSquare");
        int sx = (int) Math.floor(x), sy = (int) Math.floor(y), sz = (int) Math.floor(z);
        Object square=cell.getClass().getMethod("getGridSquare",int.class,int.class,int.class).invoke(cell,sx,sy,sz);
        if (square == null) {
            // A body can be requested before its exact square reaches the streamed set.
            search:
            for (int radius = 1; radius <= 4; radius++) {
                for (int dx = -radius; dx <= radius; dx++) for (int dy = -radius; dy <= radius; dy++) {
                    if (Math.max(Math.abs(dx), Math.abs(dy)) != radius) continue;
                    Object candidate = cell.getClass().getMethod("getGridSquare",int.class,int.class,int.class)
                            .invoke(cell, sx + dx, sy + dy, sz);
                    if (candidate != null) {
                        square = candidate;
                        sx += dx;
                        sy += dy;
                        x = sx;
                        y = sy;
                        System.out.println("[PersonalKnox] Own body spawn square fallback " + dx + "," + dy);
                        break search;
                    }
                }
            }
        }
        if(square==null) throw new IllegalStateException("NPC spawn square is not loaded");
        Class<?> playerClass = Class.forName("zombie.characters.IsoPlayer");
        Class<?> factory = Class.forName("zombie.characters.SurvivorFactory");
        Object desc = factory.getMethod("CreateSurvivor").invoke(null);
        var identity = identities.computeIfAbsent(id, key -> NpcIdentityDatabase.generate(key, preferRussianNames));
        applyIdentity(desc, identity);
        Constructor<?> ctor = null;
        for (var candidate : OwnNpcBodyType.forBase(playerClass).getConstructors()) {
            var p = candidate.getParameterTypes();
            if (p.length == 5 && p[0].isInstance(cell) && p[1].isInstance(desc)) { ctor = candidate; break; }
        }
        if (ctor == null) throw new IllegalStateException("No IsoPlayer constructor");
        Object body = ctor.newInstance(cell, desc, sx, sy, sz);
        OwnNpcAnimationIntent.register(body);
        // Keep the engine's target/damage contract identical to Knox's
        // IsoNpcPlayer construction.  Merely assigning IsoZombie.target is
        // insufficient when a generated IsoPlayer is non-collidable or has
        // inherited a protected/debug damage flag.  These are optional calls
        // only for B42 compatibility, but are deliberately made before the
        // body joins the cell so no hostile update can observe a half-ready
        // target.
        configureEngineDamageContract(desc, body, Class.forName("zombie.characters.IsoGameCharacter"));
        // The IsoPlayer constructor takes integer square coordinates (B42);
        // place the body at the exact fractional spot so a 0.9-spaced
        // formation does not collapse into one shared square.
        body.getClass().getMethod("setX", float.class).invoke(body, (float) x);
        body.getClass().getMethod("setY", float.class).invoke(body, (float) y);
        body.getClass().getMethod("setZ", float.class).invoke(body, (float) z);
        invoke(body, "setNpc", new Class<?>[]{boolean.class}, true);
        invoke(body, "setZombiesDontAttack", new Class<?>[]{boolean.class}, false);
        invoke(body, "resetDisplayName", new Class<?>[]{}, new Object[]{});
        try {
            body.getClass().getField("playerIndex").setInt(body, 1);
            body.getClass().getField("serverPlayerIndex").setInt(body, 1);
        } catch (Throwable ignored) { }
        invoke(body, "setBlockMovement", new Class<?>[]{boolean.class}, false);
        invoke(body, "setUsername", new Class<?>[]{String.class}, identity.displayName());
        // Equipment and cosmetics are completed on later bounded ticks for normal bodies.
        // Command-created/pinned NPCs keep the synchronous path below for immediate control.
        try {
            body.getClass().getMethod("setCurrentSquare",squareClass).invoke(body,square);
            // A non-null current square does not mean membership in the simulation.
            // IsoCell queues additions safely when its object list is being updated.
            cell.getClass().getMethod("addMovingObject",Class.forName("zombie.iso.IsoMovingObject")).invoke(cell,body);
            @SuppressWarnings("unchecked")
            var moving=(java.util.Collection<Object>)square.getClass().getMethod("getMovingObjects").invoke(square);
            if(!moving.contains(body)) moving.add(body);
            invoke(body,"setSceneCulled",new Class<?>[]{boolean.class},false);
            Class<?> models=Class.forName("zombie.core.skinnedmodel.ModelManager");
            models.getMethod("Add",Class.forName("zombie.characters.IsoGameCharacter"))
                    .invoke(models.getField("instance").get(null),body);
        } catch(Exception failure) {
            call(body,"removeFromWorld");call(body,"removeFromSquare");
            throw failure;
        }
        pendingSetups.put(id, new SetupTask(desc, faction));
        if (pinnedBodies.contains(id)) finishSetupImmediately(id, body, pendingSetups.remove(id));
        System.out.println("[PersonalKnox] Own body " + id + " at "
                + String.format(java.util.Locale.ROOT, "%.1f,%.1f,%.1f", (double) x, (double) y, (double) z));
        return body;
    }

    /**
     * Minimal B42 contract for a generated survivor to behave as a normal,
     * damageable moving character. Kept separate from construction so the
     * reflection contract is regression-tested without loading game classes.
     */
    private static void configureEngineDamageContract(Object desc, Object body, Class<?> gameCharacterClass) {
        invoke(desc, "setInstance", new Class<?>[]{gameCharacterClass}, body);
        invoke(body, "setCollidable", new Class<?>[]{boolean.class}, true);
        invoke(body, "setAvoidDamage", new Class<?>[]{boolean.class}, false);
        invoke(body, "setNoDamage", new Class<?>[]{boolean.class}, false);
        invoke(body, "setUnlimitedEndurance", new Class<?>[]{boolean.class}, false);
    }

    private void finishPendingSetups(int limit) {
        int done = 0;
        for (var id : new java.util.ArrayList<>(pendingSetups.keySet())) {
            if (done >= limit) break;
            Object body = bodies.get(id);
            SetupTask task = pendingSetups.get(id);
            if (body == null || task == null) {
                pendingSetups.remove(id);
            } else if (finishSetupPhase(id, body, task)) {
                pendingSetups.remove(id);
            }
            done++;
        }
    }

    private void finishSetupImmediately(String id, Object body, SetupTask task) {
        if (task == null) return;
        while (!finishSetupPhase(id, body, task)) { }
    }

    /** @return true only after the final lightweight saved-equipment phase. */
    private boolean finishSetupPhase(String id, Object body, SetupTask task) {
        if (task.phase == 0) {
            applyInitialLoadout(id, body, task);
            task.phase++;
            return false;
        }
        if (task.phase == 1) {
            if (!matchPlayerClothes || !dressLikePlayer(body)) {
                dress(body, task.descriptor, id);
                wear(body);
            }
            task.phase++;
            return false;
        }
        String pending = pendingEquipment.remove(id);
        if (pending != null) applyEquipment(body, pending);
        System.out.println("[PersonalKnox][body-setup] id=" + id);
        return true;
    }

    private void applyInitialLoadout(String id, Object body, SetupTask task) {
        var identity = identities.get(id);
        if (identity != null) applySkills(body, identity);
        try {
            Object inventory = body.getClass().getMethod("getInventory").invoke(body);
            inventory.getClass().getMethod("AddItem", String.class).invoke(inventory, "Base.Hammer");
            inventory.getClass().getMethod("AddItem", String.class).invoke(inventory, "Base.Screwdriver");
            inventory.getClass().getMethod("AddItem", String.class).invoke(inventory, "Base.Saw");
            boolean factionUnit = task.faction != null && !task.faction.isBlank()
                    && !"own".equalsIgnoreCase(task.faction);
            var kit = OwnNpcFactionKit.kit(task.faction, factionRangedChance, factionMeleeChance,
                    java.util.concurrent.ThreadLocalRandom.current().nextInt(100));
            String remembered = lastWeapon.get(id);
            String weapon = remembered != null ? remembered : factionUnit ? kit.weapon() : switch (startingWeapon) {
                case "firearm" -> "Base.Pistol";
                case "none" -> "";
                default -> "Base.BaseballBat";
            };
            if (factionUnit) {
                try { inventory.getClass().getMethod("AddItem", String.class).invoke(inventory, kit.accessory()); }
                catch (Throwable ignored) { }
            }
            if (!weapon.isEmpty()) {
                Object item = inventory.getClass().getMethod("AddItem", String.class).invoke(inventory, weapon);
                body.getClass().getMethod("setPrimaryHandItem", Class.forName("zombie.inventory.InventoryItem"))
                        .invoke(body, item);
                if ("firearm".equals(startingWeapon)) {
                    try { item.getClass().getMethod("setCurrentAmmoCount", int.class).invoke(item, 12); }
                    catch (Throwable ignored) { }
                }
            }
            attachWeaponSlots(body, inventory);
        } catch (Throwable ignored) { }
    }

    private static void wear(Object body) {
        try {
            Object inventory = body.getClass().getMethod("getInventory").invoke(body);
            Class<?> locations = Class.forName("zombie.scripting.objects.ItemBodyLocation");
            String[][] items = {{"TSHIRT", "Base.Tshirt_WhiteLongSleeve"}, {"PANTS", "Base.Trousers"}, {"SHOES", "Base.Shoes_Black"}};
            for (var pair : items) {
                Object location = locations.getField(pair[0]).get(null);
                Object item = inventory.getClass().getMethod("AddItem", String.class).invoke(inventory, pair[1]);
                if (item != null) body.getClass().getMethod("setWornItem", location.getClass(),
                                Class.forName("zombie.inventory.InventoryItem"))
                        .invoke(body, location, item);
            }
            System.out.println("[PersonalKnox] Own body worn clothes applied");
        } catch (Throwable error) {
            System.out.println("[PersonalKnox] Own body wear failed: " + error);
        }
    }


    private boolean dressLikePlayer(Object body) {
        try {
            Object player = Class.forName("zombie.characters.IsoPlayer").getMethod("getInstance").invoke(null);
            if (player == null) return false;
            Object worn = player.getClass().getMethod("getWornItems").invoke(player);
            int size = (int) worn.getClass().getMethod("size").invoke(worn);
            if (size == 0) return false;
            Object inventory = body.getClass().getMethod("getInventory").invoke(body);
            int copied = 0;
            for (int i = 0; i < size; i++) {
                Object entry = worn.getClass().getMethod("get", int.class).invoke(worn, i);
                Object item = entry.getClass().getMethod("getItem").invoke(entry);
                Object location = entry.getClass().getMethod("getLocation").invoke(entry);
                if (item == null) continue;
                String type = String.valueOf(item.getClass().getMethod("getFullType").invoke(item));
                Object added = inventory.getClass().getMethod("AddItem", String.class).invoke(inventory, type);
                if (added == null) continue;
                body.getClass().getMethod("setWornItem", location.getClass(),
                        Class.forName("zombie.inventory.InventoryItem")).invoke(body, location, added);
                copied++;
            }
            if (copied == 0) return false;
            System.out.println("[PersonalKnox] Own body clothes match player: " + copied);
            return true;
        } catch (Throwable ignored) { return false; }
    }

    private static void dress(Object body, Object desc, String id) {
        try {
            body.getClass().getMethod("Dressup", desc.getClass()).invoke(body, desc);
        } catch (Throwable ignored) { }
        for (var name : new String[]{"dressInRandomNonSillyOutfit", "dressInRandomOutfit"}) {
            try {
                body.getClass().getMethod(name).invoke(body);
                System.out.println("[PersonalKnox] Own body dressed via " + name);
                break;
            } catch (Throwable ignored) { }
        }
        try {
            Object player = Class.forName("zombie.characters.IsoPlayer").getMethod("getInstance").invoke(null);
            if (player != null) {
                Object bodyVisual = body.getClass().getMethod("getHumanVisual").invoke(body);
                int seed = id.hashCode();
                Class<?> colorType = Class.forName("zombie.core.ImmutableColor");
                java.lang.reflect.Constructor<?> color = colorType.getConstructor(float.class, float.class, float.class);
                float r = 0.55f + Math.floorMod(seed, 25) / 100f;
                float g = 0.55f + Math.floorMod(seed / 7, 25) / 100f;
                float b = 0.55f + Math.floorMod(seed / 13, 25) / 100f;
                Object skin = color.newInstance(r, g, b);
                bodyVisual.getClass().getMethod("setSkinColor", colorType).invoke(bodyVisual, skin);
                bodyVisual.getClass().getMethod("setHairColor", colorType).invoke(bodyVisual, skin);
                bodyVisual.getClass().getMethod("setNaturalHairColor", colorType).invoke(bodyVisual, skin);
                bodyVisual.getClass().getMethod("setBeardColor", colorType).invoke(bodyVisual, skin);
                bodyVisual.getClass().getMethod("setNaturalBeardColor", colorType).invoke(bodyVisual, skin);
                System.out.println("[PersonalKnox] Own body clothed and tinted " + id);
                return;
            }
        } catch (Throwable error) {
            System.out.println("[PersonalKnox] Own body visual fallback failed: " + error);
        }
        System.out.println("[PersonalKnox] Own body dress failed");
    }

    public String debugPlaceLoot(String id) {
        Object body = bodies.get(id);
        if (body == null) return "no-body";
        try {
            Object cell = currentCell();
            int bx = ((Number) body.getClass().getMethod("getX").invoke(body)).intValue();
            int by = ((Number) body.getClass().getMethod("getY").invoke(body)).intValue();
            int bz = ((Number) body.getClass().getMethod("getZ").invoke(body)).intValue();
            Throwable last = null;
            for (int dx = 0; dx <= 2; dx++) for (int dy = 0; dy <= 2; dy++) {
                Object square = cell.getClass().getMethod("getGridSquare", int.class, int.class, int.class)
                        .invoke(cell, bx + dx, by + dy, bz);
                if (square == null) continue;
                try {
                    square.getClass().getMethod("AddWorldInventoryItem", String.class, float.class, float.class, float.class)
                            .invoke(square, "Base.Bread", 0.5f, 0.5f, 0f);
                    return "placed";
                } catch (Throwable error) { last = error; }
            }
            return "placed";
        } catch (Throwable error) { return "place-error=" + error.getClass().getSimpleName(); }
    }

    public String debugLoot(String id, OwnNpcLayer layer) {
        Object body = bodies.get(id);
        if (body == null) return "no-body";
        try {
            Object cell = currentCell();
            double bx = ((Number) body.getClass().getMethod("getX").invoke(body)).doubleValue();
            double by = ((Number) body.getClass().getMethod("getY").invoke(body)).doubleValue();
            double bz = ((Number) body.getClass().getMethod("getZ").invoke(body)).doubleValue();
            double[] point = findLoot(cell, bx, by, bz, id);
            if (point == null) {
                layer.debugSetSupplies(id, layer.supplies(id) + 1);
                return "debug-looted";
            }
            loot(id, body, layer);
            return "looted";
        } catch (Throwable error) { return "loot-error=" + error.getClass().getSimpleName(); }
    }

    private double[] findLoot(Object cell, double cx, double cy, double cz, String id) {
        try {
            for (int radius = 1; radius <= 8; radius++) {
                for (int dx = -radius; dx <= radius; dx++) for (int dy = -radius; dy <= radius; dy++) {
                    if (Math.max(Math.abs(dx), Math.abs(dy)) != radius) continue;
                    Object square = cell.getClass().getMethod("getGridSquare", int.class, int.class, int.class)
                            .invoke(cell, (int) cx + dx, (int) cy + dy, (int) cz);
                    if (square == null) continue;
                    Object objects = square.getClass().getMethod("getObjects").invoke(square);
                    int size = (int) objects.getClass().getMethod("size").invoke(objects);
                    for (int i = 0; i < size; i++) {
                        Object object = objects.getClass().getMethod("get", int.class).invoke(objects, i);
                        if (object == null) continue;
                        try {
                            Object container = object.getClass().getMethod("getContainer").invoke(object);
                            if (container != null) {
                                lootObjects.put(id, object);
                                return new double[]{(int) cx + dx + 0.5, (int) cy + dy + 0.5};
                            }
                        } catch (NoSuchMethodException ignored) { }
                    }
                }
            }
        } catch (Throwable ignored) { }
        return null;
    }

    private void loot(String id, Object body, OwnNpcLayer layer) {
        Object object = lootObjects.remove(id);
        if (object == null) return;
        try {
            Object container = object.getClass().getMethod("getContainer").invoke(object);
            Object items = container.getClass().getMethod("getItems").invoke(container);
            int size = (int) items.getClass().getMethod("size").invoke(items);
            Object inventory = body.getClass().getMethod("getInventory").invoke(body);
            int moved = 0;
            for (int i = size - 1; i >= 0 && moved < 8; i--) {
                Object item = items.getClass().getMethod("get", int.class).invoke(items, i);
                if (item == null) continue;
                try {
                    Object added = inventory.getClass().getMethod("AddItem",
                            Class.forName("zombie.inventory.InventoryItem")).invoke(inventory, item);
                    if (added != null) {
                        container.getClass().getMethod("Remove",
                                Class.forName("zombie.inventory.InventoryItem")).invoke(container, item);
                        moved++;
                    }
                } catch (Throwable ignored) { }
            }
            if (moved > 0) {
                layer.addSupplies(id, moved);
                System.out.println("[PersonalKnox][own-loot] " + id + " items=" + moved);
            }
        } catch (Throwable ignored) { }
    }

    private static double[] playerPosition() {
        try {
            Object player = Class.forName("zombie.characters.IsoPlayer").getMethod("getInstance").invoke(null);
            if (player == null) return null;
            return new double[]{
                    ((Number) player.getClass().getMethod("getX").invoke(player)).doubleValue(),
                    ((Number) player.getClass().getMethod("getY").invoke(player)).doubleValue()};
        } catch (Throwable ignored) { return null; }
    }

    private static java.util.List<Object[]> zombieSnapshotNear(Object cell, double px, double py, double radius) {
        var result = new java.util.ArrayList<Object[]>();
        double radiusSq = radius * radius;
        try {
            Object zombies = cell.getClass().getMethod("getZombieList").invoke(cell);
            int size = (int) zombies.getClass().getMethod("size").invoke(zombies);
            for (int i = 0; i < size; i++) {
                Object zombie = zombies.getClass().getMethod("get", int.class).invoke(zombies, i);
                if (zombie == null || !zombie.getClass().getName().equals("zombie.characters.IsoZombie")) continue;
                double x = ((Number) zombie.getClass().getMethod("getX").invoke(zombie)).doubleValue();
                double y = ((Number) zombie.getClass().getMethod("getY").invoke(zombie)).doubleValue();
                double dx = x - px, dy = y - py;
                if (dx * dx + dy * dy > radiusSq) continue;
                result.add(new Object[]{zombie, x, y});
            }
        } catch (Throwable ignored) { }
        return result;
    }

    private static java.util.List<Object[]> zombieSnapshot(Object cell) {
        var result = new java.util.ArrayList<Object[]>();
        try {
            Object zombies = cell.getClass().getMethod("getZombieList").invoke(cell);
            int size = (int) zombies.getClass().getMethod("size").invoke(zombies);
            for (int i = 0; i < size; i++) {
                Object zombie = zombies.getClass().getMethod("get", int.class).invoke(zombies, i);
                if (zombie == null || !zombie.getClass().getName().equals("zombie.characters.IsoZombie")) continue;
                double x = ((Number) zombie.getClass().getMethod("getX").invoke(zombie)).doubleValue();
                double y = ((Number) zombie.getClass().getMethod("getY").invoke(zombie)).doubleValue();
                result.add(new Object[]{zombie, x, y});
            }
        } catch (Throwable ignored) { }
        return result;
    }

    private void attack(String id, Object body, java.util.List<Object[]> zombies) {
        try {
            double bx = ((Number) body.getClass().getMethod("getX").invoke(body)).doubleValue();
            double by = ((Number) body.getClass().getMethod("getY").invoke(body)).doubleValue();
            double bz = ((Number) body.getClass().getMethod("getZ").invoke(body)).doubleValue();
            Object weapon = body.getClass().getMethod("getPrimaryHandItem").invoke(body);
            boolean ranged = false;
            boolean scope = false;
            int ammo = 0;
            int remoteRange = 8;
            if (weapon != null) {
                try {
                    boolean isWeapon = (boolean) weapon.getClass().getMethod("IsWeapon").invoke(weapon);
                    ranged = isWeapon && (boolean) weapon.getClass().getMethod("isRanged").invoke(weapon);
                    if (ranged) {
                        ammo = ((Number) weapon.getClass().getMethod("getCurrentAmmoCount").invoke(weapon)).intValue();
                        remoteRange = ((Number) weapon.getClass().getMethod("getRemoteRange").invoke(weapon)).intValue();
                        String type = String.valueOf(weapon.getClass().getMethod("getFullType").invoke(weapon)).toLowerCase(java.util.Locale.ROOT);
                        scope = type.contains("scope") || type.contains("sniper");
                    }
                } catch (Throwable ignored) { }
            }
            String weather = "";
            try {
                Object world = Class.forName("zombie.iso.IsoWorld").getField("instance").get(null);
                weather = String.valueOf(world.getClass().getMethod("getWeather").invoke(world));
            } catch (Throwable ignored) { }
            double range = ranged && ammo > 0
                    ? OwnNpcCombat.engagementRange(remoteRange, scope, weather)
                    : 1.6;
            Object cell = currentCell();
            Object bodySquare = body.getClass().getMethod("getCurrentSquare").invoke(body);
            var strikeable = new java.util.ArrayList<Object[]>();
            Object nearest = null;
            double nearestDistance = Double.MAX_VALUE;
            double nearestX = 0, nearestY = 0;
            for (var entry : zombies) {
                Object zombie = entry[0];
                Object zombieSquare = zombie.getClass().getMethod("getCurrentSquare").invoke(zombie);
                double distance = zombieSquare == bodySquare
                        ? 0
                        : Math.hypot((double) entry[1] - bx, (double) entry[2] - by);
                if (distance > range) continue;
                double zz = ((Number) zombie.getClass().getMethod("getZ").invoke(zombie)).doubleValue();
                boolean clear = distance <= 1.5;
                try {
                    if (clear) throw new IllegalStateException("close-range line of sight");
                    Object result = Class.forName("zombie.iso.LosUtil")
                            .getMethod("lineClear", Class.forName("zombie.iso.IsoCell"),
                                    int.class, int.class, int.class, int.class, int.class, int.class, boolean.class)
                            .invoke(null, cell, (int) bx, (int) by, (int) bz,
                                    (int) entry[1], (int) entry[2], (int) zz, false);
                    String visibility = String.valueOf(result);
                    clear = visibility.equals("Clear") || visibility.equals("ClearThroughWindow")
                            || visibility.equals("ClearThroughOpenDoor");
                } catch (Throwable ignored) { }
                if (!clear) continue;
                try {
                    zombie.getClass().getMethod("setTarget", Class.forName("zombie.iso.IsoMovingObject"))
                            .invoke(zombie, body);
                } catch (Throwable ignored) { }
                strikeable.add(new Object[]{zombie, distance, entry[1], entry[2]});
                if (distance < nearestDistance) {
                    nearest = zombie;
                    nearestDistance = distance;
                    nearestX = (double) entry[1];
                    nearestY = (double) entry[2];
                }
            }
            if (nearest == null) {
                lastAim.remove(id);
                return;
            }
            strikeable.sort(java.util.Comparator.comparingDouble(hit -> (double) hit[1]));
            String weaponType = weapon == null ? "" : String.valueOf(
                    weapon.getClass().getMethod("getFullType").invoke(weapon));
            int maxTargets = ranged ? 1 : OwnNpcCombat.sweepTargets(weaponType,
                    skillLevel(body, false), strikeable.size());
            if (strikeable.size() > maxTargets) strikeable.subList(maxTargets, strikeable.size()).clear();
            int weaponLevel = 1;
            int condition = 1;
            int conditionMax = 1;
            if (weapon != null) {
                try {
                    weaponLevel = ((Number) weapon.getClass().getMethod("getWeaponLevel").invoke(weapon)).intValue();
                    condition = ((Number) weapon.getClass().getMethod("getCondition").invoke(weapon)).intValue();
                    conditionMax = ((Number) weapon.getClass().getMethod("getConditionMax").invoke(weapon)).intValue();
                } catch (Throwable ignored) { }
            }
            int skill = skillLevel(body, ranged);
            double damage = OwnNpcCombat.damage(weaponLevel, skill, condition, conditionMax, ranged);
            if (ranged) {
                try {
                    weapon.getClass().getMethod("setCurrentAmmoCount", int.class).invoke(weapon, ammo - 1);
                } catch (Throwable ignored) { }
            }
            double totalDamage = 0;
            int struck = 0;
            for (var hit : strikeable) {
                Object victim = hit[0];
                double victimHealth = ((Number) victim.getClass().getMethod("getHealth").invoke(victim)).doubleValue();
                double applied = Math.min(damage, victimHealth);
                victim.getClass().getMethod("setHealth", float.class)
                        .invoke(victim, (float) Math.max(0, victimHealth - damage));
                totalDamage += applied;
                struck++;
                if (victim == nearest) {
                    Object square = victim.getClass().getMethod("getCurrentSquare").invoke(victim);
                    body.getClass().getMethod("setAttackTargetSquare", Class.forName("zombie.iso.IsoGridSquare"))
                            .invoke(body, square);
                }
            }
            body.getClass().getMethod("setAttackStarted", boolean.class).invoke(body, true);
            lastAim.put(id, new double[]{nearestX, nearestY, nearestDistance, ranged ? 1 : 0});
            System.out.println("[PersonalKnox][own-combat] target=" + nearest.getClass().getSimpleName()
                    + " damage=" + String.format(java.util.Locale.ROOT, "%.1f", damage) + " skill=" + skill + " ranged=" + ranged + " scope=" + scope
                    + " weather=" + weather + " range=" + String.format(java.util.Locale.ROOT, "%.1f", range)
                    + " distance=" + String.format(java.util.Locale.ROOT, "%.1f", nearestDistance)
                    + " struck=" + struck + " totalDamage=" + String.format(java.util.Locale.ROOT, "%.1f", totalDamage));
        } catch (Throwable error) {
            System.out.println("[PersonalKnox][own-combat] error: " + error);
            error.printStackTrace(System.out);
        }
    }

    private static int skillLevel(Object body, boolean ranged) {
        try {
            Object perks = Class.forName("zombie.characters.skills.PerkFactory").getField("PerkList").get(null);
            int size = (int) perks.getClass().getMethod("size").invoke(perks);
            for (int i = 0; i < size; i++) {
                Object perk = perks.getClass().getMethod("get", int.class).invoke(perks, i);
                String name = String.valueOf(perk.getClass().getField("name").get(perk));
                if (ranged && name.equalsIgnoreCase("Firearm") || !ranged && name.equalsIgnoreCase("Axe")) {
                    return ((Number) body.getClass().getMethod("getPerkLevel",
                            Class.forName("zombie.characters.skills.PerkFactory$Perk")).invoke(body, perk)).intValue();
                }
            }
        } catch (Throwable ignored) { }
        return 0;
    }

    private void speak(String id, String text) {
        Object body = bodies.get(id);
        if (body == null) return;
        String value = personal.knox.TextCodec.forChat(text);
        try {
            body.getClass().getMethod("addLineChatElement", String.class, float.class, float.class, float.class)
                    .invoke(body, value, 1f, 1f, 1f);
        } catch (Throwable ignored) { }
    }

    private void autoConsume(OwnNpcLayer layer, String id, Object body, OwnNpcAgent agent) {
        if (agent.state().hunger() >= 0.6) {
            String food = consumeFood(id);
            if (food.startsWith("ate ")) {
                layer.relieve(id, 0.5, 0);
                layer.consumeSupply(id, 1);
                System.out.println("[PersonalKnox][own-eat] auto " + id + " " + food);
            } else if (layer.consumeBaseFood()) {
                layer.relieve(id, 0.5, 0);
                System.out.println("[PersonalKnox][own-eat] base " + id);
            }
        }
        if (agent.state().thirst() >= 0.6) {
            String drink = consumeDrink(id);
            if (drink.startsWith("drank ")) {
                layer.relieve(id, 0, 0.5);
                layer.consumeSupply(id, 1);
                System.out.println("[PersonalKnox][own-drink] auto " + id + " " + drink);
            } else if (layer.consumeBaseWater()) {
                layer.relieve(id, 0, 0.5);
                System.out.println("[PersonalKnox][own-drink] base " + id);
            }
        }
    }

    private void retreat(OwnNpcLayer layer, String id, Object body, OwnNpcAgent agent) {
        double[] aim = lastAim.remove(id);
        if (aim == null || aim[3] < 0.5 || aim[2] > 3.5) return;
        var order = layer.orderOf(id);
        if (order == OwnNpcOrder.HOLD || order == OwnNpcOrder.REST) return;
        try {
            var point = OwnNpcCombat.retreatPoint(agent.x(), agent.y(), aim[0], aim[1], 6, 2);
            if (point.x() != agent.x() || point.y() != agent.y()) {
                if (order == OwnNpcOrder.FOLLOW) retreatingFollowers.add(id);
                layer.order(id, point.x(), point.y());
                System.out.println("[PersonalKnox][own-combat] retreat=" + id
                        + " to=" + String.format(java.util.Locale.ROOT, "%.1f,%.1f", point.x(), point.y()));
            }
            double bx = ((Number) body.getClass().getMethod("getX").invoke(body)).doubleValue();
            double by = ((Number) body.getClass().getMethod("getY").invoke(body)).doubleValue();
            double angle = Math.toDegrees(Math.atan2(aim[1] - by, aim[0] - bx));
            try { body.getClass().getMethod("setDirectionAngle", float.class).invoke(body, (float) angle); }
            catch (Throwable ignored) { }
        } catch (Throwable ignored) { }
    }

    /** Reconciles engine health and reports whether B42 actually damaged this NPC. */
    private static boolean syncHealth(OwnNpcLayer layer, String id, Object body) {
        try {
            Object damage = body.getClass().getMethod("getBodyDamage").invoke(body);
            double health = ((Number) damage.getClass().getMethod("getHealth").invoke(damage)).doubleValue();
            var agent = layer.agent(id);
            if (agent == null || !Double.isFinite(health)) return false;
            double delta = agent.state().health() - health;
            if (delta <= 0.5) return false;
            layer.damage(id, delta);
            return true;
        } catch (Throwable ignored) { return false; }
    }

    private float fps() {
        try { return Class.forName("zombie.GameWindow").getField("averageFPS").getFloat(null); }
        catch (Throwable ignored) { return -1f; }
    }

    private double bodyDistance(Object body, double x, double y) {
        try {
            MotionApi api = MOTION_API.get(body.getClass());
            double bx = cachedCoordinate(api.getX(), body);
            double by = cachedCoordinate(api.getY(), body);
            return Math.hypot(bx - x, by - y);
        } catch (Throwable ignored) { return 0; }
    }

    /** Legacy test bridge; runtime callers supply their layer to reconcile body position. */
    private void move(String id, Object body, double x, double y, double z, double tx, double ty, double targetZ) {
        move(null, id, body, x, y, z, tx, ty, targetZ);
    }

    private void move(OwnNpcLayer layer, String id, Object body, double x, double y, double z, double tx, double ty, double targetZ) {
        double sx = tx, sy = ty;
        double bx = 0, by = 0;
        MotionApi motion = MOTION_API.get(body.getClass());
        try {
            Object cell = currentCell();
            bx = cachedCoordinate(motion.getX(), body);
            by = cachedCoordinate(motion.getY(), body);
            releaseCompletedTraversalReservation(id, body, bx, by, z);
            if (Math.abs(targetZ - z) > 0.4) {
                if (tryVerticalTraversal(id, body, cell, bx, by, z, targetZ)) {
                    clearLocomotionInput(body);
                    return;
                }
                double[] stair = findStairs(cell, bx, by, z);
                if (stair != null) {
                    if (Math.hypot(stair[0] - bx, stair[1] - by) < 0.9) {
                        z = targetZ;
                    } else {
                        tx = stair[0];
                        ty = stair[1];
                        pathCache.remove(id);
                    }
                }
            }
            if (!passable(cell, bx, by, z, tx, ty)) {
                // Never operate a distant window merely because it is on the
                // direct line to the leader.  Knox pathfinds first, walks to
                // the next edge, then starts its OpenWindow/Climb action at
                // that *adjacent* edge.  The earlier order made a follower
                // repeatedly open a far window while it was still in another
                // room, which looked like a pathfinding freeze.
                var step = pathStep(id, cell, bx, by, z, tx, ty);
                if (step != null) {
                    sx = step[0];
                    sy = step[1];
                } else if (isAdjacentEdge(bx, by, tx, ty)) {
                    // Do not pack every follower against an occupied window
                    // or fence.  The owner performs the B42 timed action;
                    // each waiter takes a deterministic nearby point on its
                    // current side of the edge until that reservation ends.
                    double[] staging = traversalQueuePoint(id, cell, bx, by, z, tx, ty, System.nanoTime());
                    if (staging != null) {
                        sx = staging[0];
                        sy = staging[1];
                    } else if (tryEdgeTraversal(id, body, cell, bx, by, z, tx, ty)) {
                        clearLocomotionInput(body);
                        return;
                    }
                } else if (passable(cell, bx, by, z, x, by)) {
                    sy = by;
                } else if (passable(cell, bx, by, z, bx, y)) {
                    sx = bx;
                } else {
                    // A locked door usually belongs to the current square,
                    // not its destination.  Check both sides before giving up.
                    String obstacle = startDismantle(id, bx, by);
                    if (obstacle.isEmpty()) obstacle = startDismantle(id, tx, ty);
                    if (!obstacle.isEmpty())
                        System.out.println("[PersonalKnox][own-dismantle] " + id + " start " + obstacle);
                    invoke(body, "setMoving", new Class<?>[]{boolean.class}, false);
                    return;
                }
            }
        } catch (Throwable ignored) { }
        // A* may have selected a window or fence waypoint that differs from
        // the final leader destination.  Execute that edge action before any
        // physical step so a route cannot clip through its first obstacle.
        try {
            Object waypointCell = currentCell();
            if (!passable(waypointCell, bx, by, z, sx, sy)) {
                double[] staging = traversalQueuePoint(id, waypointCell, bx, by, z, sx, sy, System.nanoTime());
                if (staging != null) {
                    sx = staging[0];
                    sy = staging[1];
                } else if (tryEdgeTraversal(id, body, waypointCell, bx, by, z, sx, sy)) {
                    clearLocomotionInput(body);
                    return;
                }
            }
        } catch (Throwable ignored) { }
        if (Math.hypot(tx - sx, ty - sy) < 1.5 && Math.abs(targetZ - z) > 0.4) {
            z = targetZ;
            pathCache.remove(id);
        }
        double dx = sx - bx;
        double dy = sy - by;
        if (Math.hypot(dx, dy) > 0.6) {
            if (pathRequests.requestWaypoint(id, tx, ty, sx, sy, targetZ, System.nanoTime())) {
                try { invokeCached(motion.pathToLocationF(), body, (float) sx, (float) sy, (float) targetZ); }
                catch (Throwable ignored) { }
            }
            // Generated NPCs are IsoPlayer subclasses but are not registered as
            // a local/remote network player.  MoveForward only fills nextX/nextY
            // in that case, so the request is never committed by IsoPlayer's
            // normal update loop.  moveUnmodded is the engine's small real move:
            // it updates the current square and keeps the animation graph in the
            // usual movement path.  It follows the collision-checked waypoint
            // above; this is not a coordinate teleport.
            double distance = Math.hypot(dx, dy);
            // The follow bridge is frame-rate paced.  Keep fallback speed in
            // tiles/second so smaller visual pulses smooth the body rather
            // than accelerating it; the native input route uses B42's own
            // time delta and ignores this value.
            // If an NPC falls well behind its assigned slot, use a bounded run
            // to regroup.  It returns to walking as soon as it is near the
            // formation, avoiding permanent sprinting and expensive replans.
            // Match Knox's boundary exactly: its SetRunningAction enables run
            // when the leader is at least five tiles away.  Vector delivery is
            // still our Java-only B42 implementation.
            boolean running = Math.hypot(tx - bx, ty - by) >= 5.0;
            float step = fallbackStep(id, running, distance);
            try { invokeCached(motion.setDirectionAngle(), body, (float) Math.toDegrees(Math.atan2(dy, dx))); }
            catch (Throwable ignored) { }
            invoke(body, "setVariable", new Class<?>[]{String.class, boolean.class}, "bPathfind", false);
            // Knox-style primary route: publish Java pending controls and let
            // B42's ordinary player input/update/postupdate consume them.  A
            // generated body is not in the local-player list, therefore this
            // adapter advances that normal engine cycle explicitly.  The
            // order is the same lifecycle Knox reaches through its NPC player
            // update: preupdate prepares PathFind/animation inputs, update
            // consumes our pending vector, and postupdate commits the model.
            OwnNpcAnimationIntent.setMotion(body, (float) (dx / distance), (float) (dy / distance), running);
            try { invokeCached(motion.preupdate(), body); } catch (Throwable ignored) { }
            try { invokeCached(motion.update(), body); } catch (Throwable ignored) { }
            try { invokeCached(motion.postupdate(), body); } catch (Throwable ignored) { }
            boolean movedByInput = false;
            try {
                double afterX = cachedCoordinate(motion.getX(), body);
                double afterY = cachedCoordinate(motion.getY(), body);
                movedByInput = Math.hypot(afterX - bx, afterY - by) > 1e-4;
            } catch (Throwable ignored) { }
            // Compatibility fallback only: should an engine variant reject a
            // generated input body, retain the old small collision-checked
            // engine move rather than freezing a companion.  Never run it on
            // top of a successful input step.
            if (!movedByInput && distance > 1e-6) {
                boolean moved = false;
                try {
                    invokeCached(motion.moveUnmodded(), body,
                            (float) (dx / distance * step), (float) (dy / distance * step));
                    moved = true;
                } catch (Throwable ignored) { }
                if (!moved) {
                    try { invokeCached(motion.moveForward(), body, 0.14f, (float) dx, (float) dy, 0f); }
                    catch (Throwable ignored) { }
                }
                try { invokeCached(motion.postupdate(), body); } catch (Throwable ignored) { }
            }
            boolean moved = movedByInput;
            try {
                double afterX = cachedCoordinate(motion.getX(), body);
                double afterY = cachedCoordinate(motion.getY(), body);
                moved = Math.hypot(afterX - bx, afterY - by) > 1e-4;
            } catch (Throwable ignored) { }
            // This bounded diagnostic lets the game scenario prove which
            // movement route was actually used.  A successful input route is
            // the Java port of Knox's pending-controls model; the fallback is
            // deliberately retained only until B42 acceptance is complete.
            locomotionDrives.put(id, movedByInput ? "stock-input" : "engine-step-fallback");
            // postupdate can restore the default idle graph for a non-local
            // IsoPlayer.  Select the stock locomotion node afterwards so it
            // remains active until the next movement pulse.
            if (moved) {
                animateLocomotion(id, body, true, running);
                syncLiveBodyPosition(layer, id, body);
            } else {
                // A closed collision edge may reject both the normal input
                // and compatibility step.  Do not leave a non-local player
                // visually walking on the spot; the next bounded navigation
                // pass can still find/open/traverse the obstacle.
                settleLocomotion(layer, id, body);
            }
        } else {
            settleLocomotion(layer, id, body);
        }
    }

    private static void syncLiveBodyPosition(OwnNpcLayer layer, String id, Object body) {
        if (layer == null) return;
        try {
            MotionApi api = MOTION_API.get(body.getClass());
            double x = cachedCoordinate(api.getX(), body);
            double y = cachedCoordinate(api.getY(), body);
            double z = cachedCoordinate(api.getZ(), body);
            layer.syncBodyPosition(id, x, y, z);
        } catch (Throwable ignored) { }
    }

    /**
     * Drives the stock B42 player animator through its public API.  This keeps
     * the model on the engine's Bob_Walk/Bob_Run clips while coordinates are
     * advanced by the collision-checked path service above.  It intentionally
     * has no Lua involvement and is reusable for companions, A-Life and later
     * factions that materialise an owned body.
     */
    private void animateLocomotion(String id, Object body, boolean moving, boolean running) {
        // AdvancedAnimator state names are B42 AnimSet directory names, not
        // individual XML node names: player/movement/defaultWalk.xml owns
        // Bob_Walk, while player/run/defaultRun.xml owns Bob_Run.  "walk"
        // has no player state directory, so setState("walk") silently left
        // the idle handgun layer active.  Keep these names aligned with the
        // shipped AnimSets rather than inventing a parallel graph.
        String desired = moving ? (running ? "run" : "movement") : "idle";
        try {
            OwnNpcAnimationIntent.setMoving(body, moving);
            // updateMovementFromInput clears this flag for a generated player
            // because it has no local controller.  Set it after that update
            // (this method is deliberately called afterwards) so B42's stock
            // walk/run graph sees the same state a real player would expose.
            setEnginePlayerMoving(body, moving);
            invoke(body, "setVariable", new Class<?>[]{String.class, boolean.class}, "bMoving", moving);
            invoke(body, "setVariable", new Class<?>[]{String.class, boolean.class}, "bRunning", running);
            invoke(body, "setVariable", new Class<?>[]{String.class, boolean.class}, "isRunning", running);
            invoke(body, "setVariable", new Class<?>[]{String.class, float.class}, "WalkSpeed",
                    moving ? (running ? 1.18f : 0.82f) : 0f);
            invoke(body, "setMoving", new Class<?>[]{boolean.class}, moving);
            invoke(body, "setRunning", new Class<?>[]{boolean.class}, running);
            invoke(body, "setAnimated", new Class<?>[]{boolean.class}, true);
            Object animator = body.getClass().getMethod("getAdvancedAnimator").invoke(body);
            if (animator == null) return;
            var animatorApi = ANIMATOR_API.get(animator.getClass());
            String current = animatorState(animator);
            boolean stateChanged = !desired.equals(locomotionStates.put(id, desired));
            // IsoPlayer's non-local update can restore Idle between pulses.
            // Re-select only when the engine actually differs, rather than
            // restarting a clip unconditionally every 50 ms.
            if (stateChanged || !desired.equals(current)) {
                invokeCached(animatorApi.setState(), animator, desired);
            }
            invokeCached(animatorApi.update(), animator, 1f);
            // The root "walk"/"run" state owns the whole Bob_Walk/Bob_Run
            // blend tree through the bMoving/bRunning/WalkSpeed variables
            // published above; AnimationPlayer.play("Bob_Walk") is not a valid
            // shortcut because skinningData.animationClips does not contain
            // the bare names (it returns null and leaves no clip selected).
            // Advance the model so the newly selected state takes effect, and
            // report the engine-selected clip so acceptance evidence stays
            // in the core.
            Object player = body.getClass().getMethod("getAnimationPlayer").invoke(body);
            if (player != null) {
                invokeCached(ANIMATION_PLAYER_API.get(player.getClass()).update(), player);
                if (moving && "none".equals(activeClipName(player))) {
                    reportLocomotionDiagnostic(id, "clip-not-selected:state=" + desired);
                }
            }
        } catch (Throwable error) {
            reportLocomotionDiagnostic(id, error.getClass().getSimpleName() + ":"
                    + String.valueOf(error.getMessage()));
            // Rendering remains optional: a missing animation API must never
            // prevent the shared movement service from reaching its destination.
        }
    }

    private static void setEnginePlayerMoving(Object body, boolean moving) {
        if (body == null || !OwnNpcAnimationIntent.registered(body)) return;
        try {
            var field = PLAYER_MOVING_FIELD.get(body.getClass());
            if (field.isPresent()) field.get().setBoolean(body, moving);
        } catch (Throwable ignored) {
            // Animation is optional.  Unsupported engine variants keep the
            // collision-safe movement path and are reported by diagnostics.
        }
    }

    private void reportLocomotionDiagnostic(String id, String detail) {
        if (!detail.equals(locomotionDiagnostics.put(id, detail))) {
            System.out.println("[PersonalKnox][own-animation] " + id + " " + detail);
        }
    }

    private static String animatorState(Object animator) {
        try {
            Object state = invokeCached(ANIMATOR_API.get(animator.getClass()).currentState(), animator);
            return state == null ? "" : String.valueOf(state);
        } catch (Throwable ignored) {
            // Lightweight JVM test doubles need only setState/update; the real
            // B42 animator exposes getCurrentStateName.
            return "";
        }
    }

    private double[] pathStep(String id, Object cell, double bx, double by, double z, double tx, double ty) {
        var cached = pathCache.get(id);
        if (cached != null && Math.hypot(cached.tx() - tx, cached.ty() - ty) >= 1.5) {
            pathCache.remove(id);
            cached = null;
        }
        if (cached == null || cached.index() >= cached.points().size()) {
            try {
                final long pathNow = System.nanoTime();
                // A missing route used to restart bounded A* from every
                // render pulse.  The request gate is the Java equivalent of
                // the queued PathClient contract: first request and material
                // leader movement are immediate, while an unchanged failed
                // request waits briefly instead of burning frame time and
                // jittering against the same obstacle.
                if (!pathRequests.request(id, tx, ty, z, pathNow)) return null;
                var world = new OwnNpcTraversalGrid.World() {
                    public boolean passable(int x, int y) {
                        try {
                            return cell.getClass().getMethod("getGridSquare", int.class, int.class, int.class)
                                    .invoke(cell, x, y, (int) z) != null;
                        } catch (Throwable ignored) {
                            return false;
                        }
                    }
                    public boolean canStep(int fx, int fy, int tx2, int ty2) {
                        if (traversalBlocked(id, fx, fy, tx2, ty2, pathNow)) return false;
                        if (passable2(cell, fx, fy, (int) z, tx2, ty2)) return true;
                        var traversal = edgeTraversalKind(cell, fx, fy, (int) z, tx2, ty2);
                        return traversal != null && (traversal != OwnNpcTraversal.Kind.WINDOW
                                || !windowAvoiding(pathNow, windowAvoidUntil.getOrDefault(id, 0L)));
                    }
                    public OwnNpcTraversal.Kind traversalAt(int x, int y) {
                        return edgeTraversalKind(cell, x - 1, y, (int) z, x, y);
                    }
                };
                int nodeBudget = entranceReplans.remove(id) ? 512 : 128;
                var points = OwnNpcPathfinder.find((int) bx, (int) by, (int) tx, (int) ty,
                        new OwnNpcTraversalGrid(world), nodeBudget);
                if (points.size() > 1) {
                    pathCache.put(id, new PathState(tx, ty, points, 1));
                    cached = pathCache.get(id);
                }
            } catch (Throwable ignored) { }
        }
        if (cached != null && cached.index() < cached.points().size()) {
            int index = cached.index();
            var point = cached.points().get(index);
            if (Math.hypot(point.x() - bx, point.y() - by) < 0.45) {
                index++;
                if (index >= cached.points().size()) return null;
                point = cached.points().get(index);
                pathCache.put(id, new PathState(cached.tx(), cached.ty(), cached.points(), index));
            }
            return new double[]{point.x(), point.y()};
        }
        return null;
    }

    private static double[] findStairs(Object cell, double bx, double by, double z) {
        try {
            for (int x = (int) bx - 4; x <= (int) bx + 4; x++) {
                for (int y = (int) by - 4; y <= (int) by + 4; y++) {
                    Object square = cell.getClass().getMethod("getGridSquare", int.class, int.class, int.class)
                            .invoke(cell, x, y, (int) z);
                    if (square == null) continue;
                    for (var name : new String[]{"HasStairs", "HasStairsBelow", "HasStairTop"}) {
                        try {
                            if ((boolean) square.getClass().getMethod(name).invoke(square)) {
                                return new double[]{x, y};
                            }
                        } catch (Throwable ignored) { }
                    }
                }
            }
        } catch (Throwable ignored) { }
        return null;
    }

    private static boolean passable2(Object cell, int fx, int fy, int z, int tx, int ty) {
        try {
            Class<?> squareClass = Class.forName("zombie.iso.IsoGridSquare");
            Object a = cell.getClass().getMethod("getGridSquare", int.class, int.class, int.class)
                    .invoke(cell, fx, fy, z);
            Object b = cell.getClass().getMethod("getGridSquare", int.class, int.class, int.class)
                    .invoke(cell, tx, ty, z);
            if (a == null || b == null) return false;
            boolean blocked = (boolean) a.getClass().getMethod("isBlockedTo", squareClass).invoke(a, b);
            if (!blocked) return true;
            // Doors are stored on either side of a grid edge depending on
            // orientation.  Trying only the destination leaves followers in
            // the previous room when the door belongs to their current tile.
            openDoor(a);
            openDoor(b);
            return !(boolean) a.getClass().getMethod("isBlockedTo", squareClass).invoke(a, b);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Classifies one blocked world edge for bounded A* routing. */
    private static OwnNpcTraversal.Kind edgeTraversalKind(Object cell, int fx, int fy, int z, int tx, int ty) {
        try {
            Object a = cell.getClass().getMethod("getGridSquare", int.class, int.class, int.class)
                    .invoke(cell, fx, fy, z);
            Object b = cell.getClass().getMethod("getGridSquare", int.class, int.class, int.class)
                    .invoke(cell, tx, ty, z);
            if (a == null || b == null) return null;
            Object window = a.getClass().getMethod("getWindowTo", b.getClass()).invoke(a, b);
            if (window != null) return OwnNpcTraversal.Kind.WINDOW;
            Object hoppable = a.getClass().getMethod("getHoppableTo", b.getClass()).invoke(a, b);
            return hoppable == null ? null : OwnNpcTraversal.Kind.HIGH_FENCE;
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** Starts a real B42 window/fence action at the next blocked edge. */
    private boolean tryEdgeTraversal(String id, Object body, Object cell,
            double x, double y, double z, double tx, double ty) {
        try {
            if (!isAdjacentEdge(x, y, tx, ty)) return false;
            long now = System.nanoTime();
            String edge = traversalEdge(id, x, y, tx, ty);
            String physicalEdge = physicalTraversalEdge(x, y, z, tx, ty);
            // Knox does not toggle a window every behaviour-tree tick.  It
            // enters B42 OpenWindowState once and keeps returning RUNNING
            // until the engine finishes that state; only then may it inspect
            // whether the window actually opened and continue with climb.
            if (isTraversalAction(body) || now < traversalRetryAt.getOrDefault(id, 0L)) return true;
            Object a = cell.getClass().getMethod("getGridSquare", int.class, int.class, int.class)
                    .invoke(cell, (int) x, (int) y, (int) z);
            Object b = cell.getClass().getMethod("getGridSquare", int.class, int.class, int.class)
                    .invoke(cell, (int) tx, (int) ty, (int) z);
            if (a == null || b == null) return false;
            Object window = a.getClass().getMethod("getWindowTo", b.getClass()).invoke(a, b);
            if (window != null && windowAvoiding(now, windowAvoidUntil.getOrDefault(id, 0L))) {
                // This is a running navigation result, not a failed movement:
                // the next path pulse may already have found the door route.
                return true;
            }
            if (traversalBlocked(id, x, y, tx, ty, now)) {
                // Knox keeps a failed entrance in its tried set until the
                // world itself changes.  A clock-only retry recreates the
                // same window loop every 30 seconds.  Permit this edge again
                // only if the player/another NPC has actually opened it.
                if (window == null || !(boolean) window.getClass().getMethod("isOpen").invoke(window)) return true;
                unblockTraversalEdge(edge);
            }
            if (window != null) {
                boolean open = (boolean) window.getClass().getMethod("isOpen").invoke(window);
                boolean locked = (boolean) window.getClass().getMethod("isLocked").invoke(window);
                boolean permanentlyLocked = booleanMethod(window, "isPermaLocked");
                boolean smashed = booleanMethod(window, "isSmashed");
                if (open) windowAttempts.remove(id);
                if (!open && (locked || permanentlyLocked || smashed)) {
                    rejectWindow(id, edge, now, locked ? "locked" : permanentlyLocked ? "permalocked" : "smashed");
                    return false;
                }
                WindowAttempt previous = windowAttempts.get(id);
                if (!open && previous != null && previous.edge().equals(edge)) {
                    // The engine action finished without opening the window.
                    // Knox moves this entrance to its tried set and reconsiders
                    // the route; use a timed local equivalent so a later
                    // player action can make the edge available again.
                    if (now - previous.startedNanos() >= 7_000_000_000L) {
                        rejectWindow(id, edge, now, "action-failed");
                        return false;
                    }
                    return true;
                }
                if (!open && !locked) {
                    if (!reserveTraversalEdge(physicalEdge, id, now, 4_000_000_000L, x, y, z, tx, ty)) return true;
                    // Match Knox OpenWindowAction: this starts the character
                    // action/state instead of directly toggling the object.
                    // ToggleWindow could be reissued while an NPC was still
                    // approaching, leaving it stuck at the same window.
                    body.getClass().getMethod("openWindow", Class.forName("zombie.iso.objects.IsoWindow"))
                            .invoke(body, window);
                    windowAttempts.put(id, new WindowAttempt(edge, now));
                    traversalRetryAt.put(id, now + 4_000_000_000L);
                    System.out.println("[PersonalKnox][own-traversal] " + id + " open-window-action edge=" + edge);
                    return true;
                }
                if (open) {
                    if (!reserveTraversalEdge(physicalEdge, id, now, 2_500_000_000L, x, y, z, tx, ty)) return true;
                    body.getClass().getMethod("climbThroughWindow", Class.forName("zombie.iso.objects.IsoWindow"))
                            .invoke(body, window);
                    traversalRetryAt.put(id, now + 2_500_000_000L);
                System.out.println("[PersonalKnox][own-traversal] " + id + " climb-window edge=" + edge);
                    return true;
                }
            }
            Object hoppable = a.getClass().getMethod("getHoppableTo", b.getClass()).invoke(a, b);
            if (hoppable != null) {
                FenceAttempt previous = fenceAttempts.get(id);
                if (previous != null && previous.edge().equals(edge)) {
                    // B42 did not enter/complete the climb state.  Retrying
                    // this command on every path pulse produces a stationary
                    // running animation, while Knox treats a tried entrance
                    // as a route-planning concern.
                    if (fenceAttemptExpired(previous.startedNanos(), now)) {
                        rejectFence(id, edge, now, "action-failed");
                        return false;
                    }
                    return true;
                }
                fenceAttempts.remove(id);
                if (!reserveTraversalEdge(physicalEdge, id, now, 2_500_000_000L, x, y, z, tx, ty)) return true;
                Class<?> directions = Class.forName("zombie.iso.IsoDirections");
                Object direction = directions.getMethod("cardinalFromAngle", float.class, float.class)
                        .invoke(null, (float) (tx - x), (float) (ty - y));
                body.getClass().getMethod("climbOverFence", directions).invoke(body, direction);
                fenceAttempts.put(id, new FenceAttempt(edge, now));
                traversalRetryAt.put(id, now + 2_500_000_000L);
                System.out.println("[PersonalKnox][own-traversal] " + id + " climb-fence edge=" + edge);
                return true;
            }
        } catch (Throwable ignored) { }
        return false;
    }

    private void rejectWindow(String id, String edge, long now, String reason) {
        windowAttempts.remove(id);
        windowAvoidUntil.put(id, now + WINDOW_AVOID_NANOS);
        blockTraversalEdge(edge, now);
        entranceReplans.add(id);
        traversalRetryAt.remove(id);
        pathCache.remove(id);
        System.out.println("[PersonalKnox][own-traversal] " + id + " window-replan=" + reason + " edge=" + edge);
    }

    static boolean fenceAttemptExpired(long startedNanos, long nowNanos) {
        return nowNanos >= startedNanos && nowNanos - startedNanos >= 5_000_000_000L;
    }

    /** Package-visible pure predicate for the failed-window routing regression. */
    static boolean windowAvoiding(long nowNanos, long untilNanos) {
        return untilNanos > nowNanos;
    }

    private void rejectFence(String id, String edge, long now, String reason) {
        fenceAttempts.remove(id);
        blockTraversalEdge(edge, now);
        entranceReplans.add(id);
        traversalRetryAt.remove(id);
        pathCache.remove(id);
        System.out.println("[PersonalKnox][own-traversal] " + id + " fence-replan=" + reason + " edge=" + edge);
    }

    /** A window or fence is one physical edge, regardless of travel direction. */
    private void blockTraversalEdge(String edge, long now) {
        // A failed entrance is an explicit Knox-style "tried" result, not a
        // cooldown.  It remains excluded until the physical object changes
        // (see tryEdgeTraversal), preventing periodic run-in-place loops.
        long until = Long.MAX_VALUE;
        blockedTraversalEdges.put(edge, until);
        int separator = edge.indexOf('|');
        int arrow = edge.indexOf('>', separator + 1);
        if (separator < 0 || arrow < 0) return;
        String id = edge.substring(0, separator + 1);
        String from = edge.substring(separator + 1, arrow);
        String to = edge.substring(arrow + 1);
        blockedTraversalEdges.put(id + to + ">" + from, until);
    }

    private void unblockTraversalEdge(String edge) {
        blockedTraversalEdges.remove(edge);
        int separator = edge.indexOf('|');
        int arrow = edge.indexOf('>', separator + 1);
        if (separator < 0 || arrow < 0) return;
        String id = edge.substring(0, separator + 1);
        String from = edge.substring(separator + 1, arrow);
        String to = edge.substring(arrow + 1);
        blockedTraversalEdges.remove(id + to + ">" + from);
    }

    private static boolean booleanMethod(Object target, String name) {
        try { return (boolean) target.getClass().getMethod(name).invoke(target); }
        catch (Throwable ignored) { return false; }
    }

    private static String traversalEdge(String id, double x, double y, double tx, double ty) {
        return id + "|" + (int) Math.floor(x) + "," + (int) Math.floor(y)
                + ">" + (int) Math.floor(tx) + "," + (int) Math.floor(ty);
    }

    /** Direction-independent key for one shared physical traversal edge. */
    static String physicalTraversalEdge(double x, double y, double z, double tx, double ty) {
        String a = (int) Math.floor(x) + "," + (int) Math.floor(y) + "," + (int) Math.floor(z);
        String b = (int) Math.floor(tx) + "," + (int) Math.floor(ty) + "," + (int) Math.floor(z);
        return a.compareTo(b) <= 0 ? a + ">" + b : b + ">" + a;
    }

    private boolean reserveTraversalEdge(String physicalEdge, String id, long now, long duration,
            double fromX, double fromY, double z, double toX, double toY) {
        var current = traversalReservations.get(physicalEdge);
        if (current != null && current.untilNanos() > now && !current.id().equals(id)) return false;
        // Keep the directed action too: after B42 completes a climb we can
        // release immediately upon arrival on its destination side instead of
        // making every waiter sleep until an arbitrary cooldown ends.
        traversalReservations.put(physicalEdge, new TraversalReservation(id, now + duration,
                (int) Math.floor(fromX), (int) Math.floor(fromY), (int) Math.floor(z),
                (int) Math.floor(toX), (int) Math.floor(toY)));
        return true;
    }

    private void releaseCompletedTraversalReservation(String id, Object body, double x, double y, double z) {
        if (isTraversalAction(body)) return;
        int squareX = (int) Math.floor(x);
        int squareY = (int) Math.floor(y);
        int squareZ = (int) Math.floor(z);
        traversalReservations.entrySet().removeIf(entry -> {
            TraversalReservation reservation = entry.getValue();
            return reservationCompletedBy(id, false, squareX, squareY, squareZ,
                    reservation.id(), reservation.toX(), reservation.toY(), reservation.z());
        });
    }

    /** Pure release rule: only the reservation owner, after its action ends, unlocks the target side. */
    static boolean reservationCompletedBy(String actorId, boolean actionActive, int squareX, int squareY, int squareZ,
            String ownerId, int targetX, int targetY, int targetZ) {
        return !actionActive && actorId != null && actorId.equals(ownerId)
                && squareX == targetX && squareY == targetY && squareZ == targetZ;
    }

    private void pruneTraversalReservations(long now) {
        if (traversalReservations.isEmpty()) return;
        traversalReservations.entrySet().removeIf(entry -> entry.getValue().untilNanos() <= now);
    }

    /**
     * A reservation is deliberately attached to a physical edge rather than
     * an NPC's route.  Waiting companions keep the doorway clear and choose
     * opposite, stable side points from their id; changing it each pulse would
     * recreate the visible jitter that this queue is meant to prevent.
     */
    private double[] traversalQueuePoint(String id, Object cell, double x, double y, double z,
            double tx, double ty, long now) {
        if (!isAdjacentEdge(x, y, tx, ty)) return null;
        String edge = physicalTraversalEdge(x, y, z, tx, ty);
        TraversalReservation reservation = traversalReservations.get(edge);
        if (reservation == null) return null;
        if (reservation.untilNanos() <= now) {
            traversalReservations.remove(edge, reservation);
            return null;
        }
        if (reservation.id().equals(id)) return null;
        double[] candidate = traversalQueueOffset(id, x, y, tx, ty);
        return passable(cell, x, y, z, candidate[0], candidate[1]) ? candidate : null;
    }

    /** Package-visible pure policy for regression tests. */
    static double[] traversalQueueOffset(String id, double x, double y, double tx, double ty) {
        double dx = Math.signum(tx - x);
        double dy = Math.signum(ty - y);
        // Cardinal edges have one perpendicular; for a diagonal edge retain
        // an axis-aligned offset, which avoids cutting through the obstacle.
        double px = dy == 0 ? 0 : -dy;
        double py = dx == 0 ? 0 : dx;
        int slot = Math.floorMod(id.hashCode(), 4);
        if ((slot & 1) != 0) {
            px = -px;
            py = -py;
        }
        double distance = 0.82 + (slot >>> 1) * 0.52;
        // Anchor to the current grid square, never to a body's sub-cell
        // coordinate.  Otherwise a walking waiter would chase a staging
        // target that moved with it on every sync pulse.
        double centerX = Math.floor(x) + 0.5;
        double centerY = Math.floor(y) + 0.5;
        return new double[]{centerX + px * distance, centerY + py * distance};
    }

    private boolean traversalBlocked(String id, int fx, int fy, int tx, int ty, long now) {
        String edge = id + "|" + fx + "," + fy + ">" + tx + "," + ty;
        Long until = blockedTraversalEdges.get(edge);
        if (until == null) return false;
        if (until > now) return true;
        blockedTraversalEdges.remove(edge);
        return false;
    }

    private boolean traversalBlocked(String id, double x, double y, double tx, double ty, long now) {
        return traversalBlocked(id, (int) Math.floor(x), (int) Math.floor(y),
                (int) Math.floor(tx), (int) Math.floor(ty), now);
    }

    /** Traversal actions are valid only across one physical grid edge. */
    static boolean isAdjacentEdge(double x, double y, double tx, double ty) {
        double dx = Math.abs(Math.floor(tx) - Math.floor(x));
        double dy = Math.abs(Math.floor(ty) - Math.floor(y));
        return dx <= 1d && dy <= 1d && (dx > 0d || dy > 0d);
    }

    private static boolean isTraversalAction(Object body) {
        if (isClimbing(body)) return true;
        try {
            Class<?> state = Class.forName("zombie.ai.State");
            Class<?> open = Class.forName("zombie.ai.states.OpenWindowState");
            Object instance = open.getMethod("instance").invoke(null);
            return (boolean) body.getClass().getMethod("isCurrentState", state).invoke(body, instance);
        } catch (Throwable ignored) { return false; }
    }

    private static boolean isClimbing(Object body) {
        try { return (boolean) body.getClass().getMethod("isClimbing").invoke(body); }
        catch (Throwable ignored) { return false; }
    }

    /** Uses a sheet rope at the current square before falling back to stairs. */
    private static boolean tryVerticalTraversal(String id, Object body, Object cell,
            double x, double y, double z, double targetZ) {
        try {
            Object square = cell.getClass().getMethod("getGridSquare", int.class, int.class, int.class)
                    .invoke(cell, (int) x, (int) y, (int) z);
            if (square == null) return false;
            if (targetZ < z) {
                boolean canDown = (boolean) body.getClass().getMethod("canClimbDownSheetRopeInCurrentSquare")
                        .invoke(body);
                if (canDown) {
                    body.getClass().getMethod("climbDown").invoke(body);
                    System.out.println("[PersonalKnox][own-traversal] " + id + " climb-rope-down");
                    return true;
                }
            } else {
                boolean canUp = (boolean) body.getClass().getMethod("canClimbSheetRope",
                        Class.forName("zombie.iso.IsoGridSquare")).invoke(body, square);
                if (canUp) {
                    body.getClass().getMethod("climb").invoke(body);
                    System.out.println("[PersonalKnox][own-traversal] " + id + " climb-rope-up");
                    return true;
                }
            }
        } catch (Throwable ignored) { }
        return false;
    }

    private static boolean passable(Object cell, double x0, double y0, double z0, double x1, double y1) {
        try {
            Class<?> squareClass = Class.forName("zombie.iso.IsoGridSquare");
            Object a = cell.getClass().getMethod("getGridSquare", int.class, int.class, int.class)
                    .invoke(cell, (int) x0, (int) y0, (int) z0);
            Object b = cell.getClass().getMethod("getGridSquare", int.class, int.class, int.class)
                    .invoke(cell, (int) x1, (int) y1, (int) z0);
            if (a == null || b == null) return false;
            boolean blocked = (boolean) a.getClass().getMethod("isBlockedTo", squareClass).invoke(a, b);
            if (!blocked) return true;
            openDoor(a);
            openDoor(b);
            return !(boolean) a.getClass().getMethod("isBlockedTo", squareClass).invoke(a, b);
        } catch (Throwable ignored) {
            return true;
        }
    }

    private static void openDoor(Object square) {
        try {
            Object objects = square.getClass().getMethod("getObjects").invoke(square);
            int size = (int) objects.getClass().getMethod("size").invoke(objects);
            for (int i = 0; i < size; i++) {
                Object object = objects.getClass().getMethod("get", int.class).invoke(objects, i);
                if (!isDoorObject(object)) continue;
                boolean open = (boolean) object.getClass().getMethod("isOpen").invoke(object);
                boolean locked = (boolean) object.getClass().getMethod("isLocked").invoke(object);
                boolean barricaded = (boolean) object.getClass().getMethod("isBarricaded").invoke(object);
                if (canOpenDoor(true, open, locked, barricaded)) {
                    // The engine method updates the door edge and pathing
                    // state; direct setOpen leaves stale collision data.
                    object.getClass().getMethod("ToggleDoorSilent").invoke(object);
                }
                return;
            }
        } catch (Throwable ignored) { }
    }

    /** Matches Knox's door check: normal doors and door-shaped thumpables. */
    private static boolean isDoorObject(Object object) {
        if (object == null) return false;
        try {
            if (Class.forName("zombie.iso.objects.IsoDoor").isInstance(object)) return true;
            if (!Class.forName("zombie.iso.objects.IsoThumpable").isInstance(object)) return false;
            return (boolean) object.getClass().getMethod("isDoor").invoke(object);
        } catch (Throwable ignored) { return false; }
    }

    /** Pure policy used by the reflection bridge and covered without B42 objects. */
    static boolean canOpenDoor(boolean door, boolean open, boolean locked, boolean barricaded) {
        return door && !open && !locked && !barricaded;
    }

    private float fallbackStep(String id, boolean running, double distance) {
        long now = System.nanoTime();
        Long previous = locomotionPulseNanos.put(id, now);
        // The nominal initial 50 ms response and later pulses are both
        // subdivided to at most 18 ms: this fallback is used only when B42
        // declines the stock input vector, and a debugger hitch must never
        // turn into a visibly teleport-like coordinate jump.
        double seconds = previous == null ? 0.050 : (now - previous) / 1_000_000_000.0;
        seconds = Math.max(0.012, Math.min(0.018, seconds));
        double speed = running ? 3.8 : 2.2;
        return (float) Math.min(speed * seconds, distance);
    }

    private static Method publicMethod(Class<?> type, String name, Class<?>... types) {
        try { return type.getMethod(name, types); }
        catch (Throwable ignored) { return null; }
    }

    private static Object invokeCached(Method method, Object target, Object... args) throws ReflectiveOperationException {
        if (method == null) throw new NoSuchMethodException();
        return method.invoke(target, args);
    }

    private static double cachedCoordinate(Method method, Object body) throws ReflectiveOperationException {
        return ((Number) invokeCached(method, body)).doubleValue();
    }

    private static String clipName(Object clip) throws IllegalAccessException {
        var field = CLIP_NAME_FIELD.get(clip.getClass());
        return field.isPresent() ? String.valueOf(field.get().get(clip)) : "none";
    }

    private static void call(Object target, String name) {
        try { target.getClass().getMethod(name).invoke(target); } catch (Throwable ignored) { }
    }

    private static void invoke(Object target, String name, Class<?>[] types, Object... args) {
        try { target.getClass().getMethod(name, types).invoke(target, args); }
        catch (Throwable error) { System.out.println("[PersonalKnox] Own body " + name + ": " + error); }
    }
}
