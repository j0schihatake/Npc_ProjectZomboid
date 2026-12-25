package personal.knox.alife;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Deterministic, bounded simulation. The adapter submits squad snapshots and
 * receives events; near squads are left to the game, far squads are simplified.
 */
public final class AlifeWorld {
    public static final double NEAR_RADIUS = 80;
    public static final double FAR_STEP = 8;

    private final Random random;
    private final Map<String, Squad> squads = new LinkedHashMap<>();
    private final AlifeTickScheduler squadScheduler = new AlifeTickScheduler();
    private final Map<String, Outpost> outposts = new LinkedHashMap<>();
    private final Map<String, FactionPresence.State> presence = new LinkedHashMap<>();
    private final Map<String, FactionEconomy> economies = new LinkedHashMap<>();
    private final Map<String, Long> lastExpand = new LinkedHashMap<>();
    private final Map<String, Long> lastStarving = new LinkedHashMap<>();
    private final Map<String, ResourceNodeState> nodes = new LinkedHashMap<>();
    private final java.util.List<Raid> raids = new java.util.ArrayList<>();
    private long lastNodeIncome = Long.MIN_VALUE / 2;
    private long respawnDelayMillis = 600_000;
    private final Relations relations = new Relations();
    private final Map<String, AlifeSquadState> squadStates = new LinkedHashMap<>();
    private final AlifeEncounterLog encounters = new AlifeEncounterLog(64);
    private final AlifeRadioSilence radioSilence = new AlifeRadioSilence();
    private final AlifeRadioChannel radioChannel = new AlifeRadioChannel();
    private final AlifeSettings settings = new AlifeSettings();
    private int lastDirectorDay = -1;
    private AlifeAftermath lastAftermath = new AlifeAftermath(0, 0, 0, 0, 0, 0);
    private long now;

    public AlifeWorld(long seed) { random = new Random(seed); }

    public Relations relations() { return relations; }
    public int squadCount() { return squads.size(); }
    public Squad squad(String id) { return squads.get(id); }
    public List<Squad> squads() { return List.copyOf(squads.values()); }
    public int outpostCount() { return outposts.size(); }
    public Outpost outpost(String id) { return outposts.get(id); }
    public List<Outpost> outposts() { return List.copyOf(outposts.values()); }

    public void addOutpost(Outpost outpost) {
        if (outpost == null) throw new IllegalArgumentException("Missing outpost");
        if (outposts.containsKey(outpost.id())) throw new IllegalArgumentException("Duplicate outpost");
        outposts.put(outpost.id(), outpost);
    }

    public void updateOutpost(Outpost outpost) {
        if (outpost == null || !outposts.containsKey(outpost.id()))
            throw new IllegalArgumentException("Unknown outpost");
        outposts.put(outpost.id(), outpost);
    }

    public Outpost removeOutpost(String id) { return outposts.remove(id); }

    public void setRespawnDelayMillis(long value) {
        if (value <= 0) throw new IllegalArgumentException("Invalid respawn delay");
        respawnDelayMillis = value;
    }

    public void addResourceNode(ResourceNode node) {
        if (node == null || nodes.containsKey(node.id()))
            throw new IllegalArgumentException("Duplicate or missing resource node");
        nodes.put(node.id(), new ResourceNodeState(node));
    }

    public ResourceNode resourceNode(String id) {
        var state = nodes.get(id);
        return state == null ? null : state.node();
    }

    public java.util.List<ResourceNode> resourceNodes() {
        var result = new java.util.ArrayList<ResourceNode>();
        for (var state : nodes.values()) result.add(state.node());
        return java.util.List.copyOf(result);
    }

    public AlifeEvent captureResourceNode(String nodeId, String factionId, long time) {
        var state = nodes.get(nodeId);
        if (state == null) throw new IllegalArgumentException("Unknown resource node");
        var node = state.node().withController(factionId);
        nodes.put(nodeId, new ResourceNodeState(node));
        return new AlifeEvent(AlifeEvent.Type.NODE_CAPTURED, nodeId, factionId,
                node.x(), node.y(), node.z(), "captured");
    }

    public AlifeEvent startRaid(Raid raid) {
        if (raid == null || raids.stream().anyMatch(r -> r.id().equals(raid.id())))
            throw new IllegalArgumentException("Duplicate or missing raid");
        raids.add(raid);
        return new AlifeEvent(AlifeEvent.Type.RAID_STARTED, raid.id(), raid.attackerFactionId(),
                0, 0, 0, raid.targetKind().name());
    }

    public AssaultResolver.Result resolveRaid(String raidId, double attackerGear,
                                               int defenders, double defenderGear, int roll) {
        var raid = raids.stream().filter(r -> r.id().equals(raidId)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown raid"));
        var result = AssaultResolver.resolve(raid.size(), attackerGear, defenders, defenderGear, roll);
        var next = result.attackersWin() ? Raid.State.WON : Raid.State.LOST;
        raids.replaceAll(r -> r.id().equals(raidId) ? r.withState(next) : r);
        return result;
    }

    public java.util.List<Raid> raids() { return java.util.List.copyOf(raids); }

    public void addFactionEconomy(String factionId, FactionEconomy economy) {
        if (factionId == null || economy == null || economies.containsKey(factionId))
            throw new IllegalArgumentException("Duplicate or missing faction economy");
        economies.put(factionId, economy);
    }

    public FactionEconomy factionEconomy(String factionId) { return economies.get(factionId); }

    public void addFactionPresence(FactionPresence.State state) {
        if (state == null || presence.containsKey(state.factionId()))
            throw new IllegalArgumentException("Duplicate or missing faction presence");
        presence.put(state.factionId(), state);
    }

    public FactionPresence.State factionPresence(String factionId) {
        return presence.get(factionId);
    }

    public void loseFactionSquad(String factionId, long nowMillis) {
        var state = presence.get(factionId);
        if (state == null) throw new IllegalArgumentException("Unknown faction");
        presence.put(factionId, FactionPresence.afterLoss(state, nowMillis));
    }

    public java.util.List<String> respawnReady(long nowMillis, long delayMillis) {
        var ready = new java.util.ArrayList<String>();
        for (var entry : presence.entrySet()) {
            if (FactionPresence.shouldRespawn(entry.getValue(), nowMillis, delayMillis))
                ready.add(entry.getKey());
        }
        return java.util.List.copyOf(ready);
    }

    public void respawnFaction(String factionId, int members, long nowMillis) {
        var state = presence.get(factionId);
        if (state == null) throw new IllegalArgumentException("Unknown faction");
        presence.put(factionId, FactionPresence.respawn(state, members, nowMillis));
    }

    public boolean canDispatch(String outpostId) {
        var outpost = outposts.get(outpostId);
        return outpost != null && outpost.canDispatch();
    }

    public void addSquad(Squad squad) {
        if (squad == null) throw new IllegalArgumentException("Missing squad");
        if (squads.containsKey(squad.id())) throw new IllegalArgumentException("Duplicate squad");
        squads.put(squad.id(), squad);
        squadStates.putIfAbsent(squad.id(), AlifeSquadState.from(squad, ""));
    }

    public void updateSquad(Squad squad) {
        if (squad == null || !squads.containsKey(squad.id()))
            throw new IllegalArgumentException("Unknown squad");
        squads.put(squad.id(), squad);
    }

    public Squad removeSquad(String id) { return squads.remove(id); }

    public AlifeSquadState squadState(String id) { return squadStates.get(id); }
    public int stateCount() { return squadStates.size(); }
    public AlifeEncounterLog encounters() { return encounters; }
    public String silenceOutpost(String id, int day, int days) { return radioSilence.silence(id, day, days); }
    public boolean outpostSilent(String id, int day) { return radioSilence.silent(id, day); }
    public String operation(int attackers, int defenders, int power, int roll, int day, String faction, String outpost) {
        var result = AlifeOperation.run(attackers, defenders, power, power, roll, day, faction,
                encounters, radioSilence, outpost);
        lastAftermath = AlifeAftermath.from(result, day);
        return "winner=" + result.winner() + " loss=" + result.attackerLoss()
                + " wounded=" + result.wounded() + " " + result.radio();
    }

    public AlifeSettings settings() { return settings; }
    public String directorChoice(int seed, int day) {
        var choice = AlifeDirector.choose(seed, day);
        return "day=" + choice.day() + " situation=" + choice.kind() + " raid=" + choice.raid();
    }
    public boolean directorReady(int day) { return AlifeDirector.ready(lastDirectorDay, day, settings.get("eventFrequency")); }
    public void directorDay(int day) { lastDirectorDay = day; }

    public String radioCall(String factionId, int day, int standing) {
        return radioChannel.call(factionId, day, standing);
    }

    public String aftermath() {
        return "bodies=" + lastAftermath.bodies() + " food=" + lastAftermath.food()
                + " meds=" + lastAftermath.meds() + " ammo=" + lastAftermath.ammo()
                + " zombies=" + lastAftermath.zombiesAttracted();
    }

    public List<AlifeEvent> tick(long time, double px, double py, double pz, int budget) {
        if (time < 0 || budget < 0) throw new IllegalArgumentException("Invalid tick");
        if (!Double.isFinite(px + py + pz)) throw new IllegalArgumentException("Invalid player position");
        if (time < now) throw new IllegalArgumentException("Time moved backwards");
        now = time;
        relations.decay(now);
        var events = new ArrayList<AlifeEvent>();
        var scheduledSquads = squadScheduler.take(new ArrayList<>(squads.keySet()), budget);
        for (String squadId : scheduledSquads) {
            var squad = squads.get(squadId);
            if (squad == null) continue;
            if (squad.distanceTo(px, py) <= NEAR_RADIUS) {
                events.add(new AlifeEvent(AlifeEvent.Type.NEAR_SQUAD, squad.id(), squad.factionId(),
                        squad.x(), squad.y(), squad.z(), squad.task().name()));
                continue;
            }
            double dx = squad.targetX() - squad.x();
            double dy = squad.targetY() - squad.y();
            double length = Math.hypot(dx, dy);
            double nx = squad.x();
            double ny = squad.y();
            if (length > 1e-6) {
                double step = Math.min(FAR_STEP, length);
                nx += dx / length * step;
                ny += dy / length * step;
            }
            int supplies = Math.max(0, squad.supplies() - 1);
            var updated = squad.moved(nx, ny, squad.z()).withSupplies(supplies);
            squads.put(squad.id(), updated);
            events.add(new AlifeEvent(AlifeEvent.Type.FAR_MOVE, squad.id(), squad.factionId(),
                    nx, ny, squad.z(), squad.task().name()));
            if (supplies == 0) {
                events.add(new AlifeEvent(AlifeEvent.Type.FAR_RETURN, squad.id(), squad.factionId(),
                        nx, ny, squad.z(), "no_supplies"));
            } else if (squad.task() == Squad.Task.PATROL && random.nextInt(100) < 10) {
                events.add(new AlifeEvent(AlifeEvent.Type.FAR_ENCOUNTER, squad.id(), squad.factionId(),
                        nx, ny, squad.z(), "patrol"));
                encounters.add((int) (time / 60_000L), squad.factionId(), nx, ny, "patrol");
            }
        }
        for (var entry : new ArrayList<>(outposts.entrySet())) {
            var outpost = entry.getValue();
            if (!outpost.radio() || outpost.supplies() <= 0) continue;
            int supplies = outpost.supplies() - 1;
            boolean radio = supplies > 0;
            outposts.put(outpost.id(), outpost.withSupplies(supplies).withRadio(radio));
            if (!radio) {
                events.add(new AlifeEvent(AlifeEvent.Type.OUTPOST_SILENT, outpost.id(), outpost.factionId(),
                        outpost.x(), outpost.y(), outpost.z(), "radio_off"));
                radioSilence.silence(outpost.id(), (int) (time / 60_000L), 1);
            }
        }
        if (time - lastNodeIncome >= 60_000L) {
            lastNodeIncome = time;
            for (var state : nodes.values()) {
                int harvested = state.harvest(1);
                var economy = economies.get(state.node().controller());
                if (harvested > 0 && economy != null) {
                    economy.add(FactionEconomy.Resource.valueOf(state.node().kind().name()), harvested);
                }
                if (!state.active() && state.refreshAt() == 0) {
                    state.scheduleRefresh(time, 600_000L);
                }
                state.tryRefresh(time);
            }
        }
        int day = (int) (time / 60_000L);
        if (lastDirectorDay < 0) lastDirectorDay = day;
        if (lastDirectorDay >= 0 && AlifeDirector.ready(lastDirectorDay, day, settings.get("eventFrequency"))) {
            lastDirectorDay = day;
            var choice = AlifeDirector.choose((int) (time / 60_000L), day);
            var type = switch (choice.kind()) {
                case PATROL -> AlifeEvent.Type.SITUATION_PATROL;
                case HIGHWAY_AMBUSH -> AlifeEvent.Type.SITUATION_AMBUSH;
                case CHECKPOINT -> AlifeEvent.Type.SITUATION_CHECKPOINT;
                case BROKEN_CAR -> AlifeEvent.Type.SITUATION_BROKEN_CAR;
                case OCCUPIED_HOUSE -> AlifeEvent.Type.SITUATION_OCCUPIED_HOUSE;
                case SNIPER -> AlifeEvent.Type.SITUATION_SNIPER;
                case PUNITIVE_RAID -> AlifeEvent.Type.SITUATION_PUNITIVE;
                case BASE_RAID -> AlifeEvent.Type.SITUATION_BASE_RAID;
            };
            events.add(new AlifeEvent(type, "director", "alife", px, py, pz, choice.kind().name()));
        }
        for (var entry : economies.entrySet()) {
            var economy = entry.getValue();
            boolean starving = economy.tick(1, 1);
            long lastHunger = lastStarving.getOrDefault(entry.getKey(), Long.MIN_VALUE / 2);
            if (starving && time - lastHunger >= 600_000L) {
                lastStarving.put(entry.getKey(), time);
                events.add(new AlifeEvent(AlifeEvent.Type.FACTION_STARVING, entry.getKey(), entry.getKey(),
                        px, py, pz, "supplies"));
            }
            long last = lastExpand.getOrDefault(entry.getKey(), 0L);
            boolean ready = !lastExpand.containsKey(entry.getKey()) || time - last >= 3_600_000L;
            if (economy.canExpand() && ready) {
                economy.consume(FactionEconomy.Resource.FOOD, 20);
                economy.consume(FactionEconomy.Resource.WATER, 10);
                economy.consume(FactionEconomy.Resource.MATERIALS, 10);
                lastExpand.put(entry.getKey(), time);
                events.add(new AlifeEvent(AlifeEvent.Type.FACTION_EXPAND, entry.getKey(), entry.getKey(),
                        px, py, pz, "base"));
            }
        }
        for (var factionId : respawnReady(time, respawnDelayMillis)) {
            respawnFaction(factionId, 1, time);
            events.add(new AlifeEvent(AlifeEvent.Type.FACTION_RETURN, factionId, factionId,
                    px, py, pz, "edge"));
        }
        return events;
    }
}
