package personal.knox;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import me.zed_0xff.zombie_buddy.Exposer;
import personal.knox.npc.NpcNeeds;
import personal.knox.ItemNeedPolicy;

@Exposer.LuaClass
public final class PersonalKnoxAPI {
    private record Dialogue(int id, String topic, String condition, String text) {}
    private static final PersonalKnoxAPI INSTANCE = new PersonalKnoxAPI();

    static {
        personal.knox.npc.own.TraitBootstrap.register();
    }
    private final List<Dialogue> dialogues;
    private final ReactionDirector reactions = new ReactionDirector();
    private final PlayerCare care = new PlayerCare();
    public static PersonalKnoxAPI getInstance() { return INSTANCE; }
    private final personal.knox.npc.own.OwnNpcPopulation ownPopulation = new personal.knox.npc.own.OwnNpcPopulation();
    private final personal.knox.npc.own.OwnNpcLayer ownLayer = new personal.knox.npc.own.OwnNpcLayer();
    private final personal.knox.npc.own.OwnNpcBodyAdapter ownBodies = new personal.knox.npc.own.OwnNpcBodyAdapter();
    private final personal.knox.npc.own.OwnNpcGameClock ownGameClock = new personal.knox.npc.own.OwnNpcGameClock();
    private double lastFollowPulseX = Double.NaN;
    private double lastFollowPulseY = Double.NaN;
    private final personal.knox.npc.ZombiePathPolicy zombiePath = new personal.knox.npc.ZombiePathPolicy();
    private final personal.knox.db.ModDatabase database = personal.knox.db.ModDatabase.getInstance();

    public void ownGroup(String id, String faction, int members, double x, double y) {
        int effective = members;
        if ("player-squad".equals(id) && effective <= 0) effective = ownLayer.count();
        var group = new personal.knox.npc.own.OwnNpcPopulation.Group(id, faction,
                personal.knox.npc.own.OwnNpcPopulation.Group.Kind.PLAYER_SQUAD,
                effective, x, y, x, y);
        if (ownPopulation.group(id) == null) ownPopulation.add(group);
        else ownPopulation.update(group);
    }

    public int ownSync(double px, double py, double radius, int perGroup) {
        return personal.knox.npc.own.OwnNpcSpawner.sync(ownPopulation, ownLayer, px, py, radius, perGroup);
    }

    public String knoxStatus() { return KnoxBridge.status(); }
    public int knoxGroupMembers(Object player) { return KnoxBridge.groupMembers(player); }
    public double knoxSafehouseX(Object player) {
        var p = KnoxBridge.safehousePosition(player);
        return p == null ? 0 : p[0];
    }

    public double knoxSafehouseY(Object player) {
        var p = KnoxBridge.safehousePosition(player);
        return p == null ? 0 : p[1];
    }


    public String knoxMemberSnapshot(Object player) { return KnoxBridge.groupMemberSnapshot(player); }
    public int knoxMemberCount(Object player) {
        return KnoxRoster.parse(KnoxBridge.groupMemberSnapshot(player)).size();
    }

    public String knoxMemberIds(Object player) {
        var members = KnoxRoster.parse(KnoxBridge.groupMemberSnapshot(player));
        var text = new java.lang.StringBuilder();
        for (var member : members) text.append(member.id()).append(';');
        return text.toString();
    }







    public String ownTextForChat(String text) { return TextCodec.forChat(text); }

    public boolean ownSpeakById(String id, String text) {
        Object body = ownBodies.body(id);
        if (body == null) return false;
        ownSpeak(body, text);
        return true;
    }

    public void ownSpeak(Object speaker, String text) {
        if (speaker == null) return;
        String value = TextCodec.forChat(text);
        try {
            speaker.getClass().getMethod("addLineChatElement", String.class, float.class, float.class, float.class)
                    .invoke(speaker, value, 1f, 1f, 1f);
        } catch (Throwable ignored) {
            try { speaker.getClass().getMethod("Say", String.class).invoke(speaker, value); }
            catch (Throwable ignored2) { }
        }
    }

    public String dbSetting(String key, String fallback) { return database.getSetting(key, fallback); }
    public void dbSetSetting(String key, String value) { database.setSetting(key, value); }
    public String dbSettings() { return database.allSettings(); }
    public String dbPath() { return database.path().toString(); }
    public void dbUseSave(String folder) { database.useSave(folder); }
    public String dbSaveFolder() {
        try {
            var type = Class.forName("zombie.core.Core");
            try {
                var world = type.getField("gameSaveWorld").get(null);
                if (world != null && !String.valueOf(world).isBlank()) {
                    var name = String.valueOf(world);
                    try {
                        var cache = String.valueOf(type.getMethod("getLuaCacheDir").invoke(null));
                        var candidate = java.nio.file.Path.of(cache).getParent().resolve("Saves").resolve("Sandbox").resolve(name);
                        if (java.nio.file.Files.isDirectory(candidate)) return candidate.toString();
                    } catch (Throwable ignored) { }
                    try {
                        var docs = String.valueOf(type.getMethod("getMyDocumentFolder").invoke(null));
                        var candidate = java.nio.file.Path.of(docs).resolve("Saves").resolve("Sandbox").resolve(name);
                        if (java.nio.file.Files.isDirectory(candidate)) return candidate.toString();
                    } catch (Throwable ignored) { }
                    return name;
                }
            } catch (Throwable ignored) { }
            var core = type.getMethod("getInstance").invoke(null);
            var folder = core.getClass().getMethod("getSaveFolder").invoke(core);
            return folder == null ? "" : String.valueOf(folder);
        } catch (Throwable error) { return ""; }
    }
    public String dbCounts() { return database.counts(); }
    public boolean dbBackup(String target) { return database.backup(java.nio.file.Path.of(target)); }
    public boolean dbBackupNow() { return database.backupNow(); }
    public boolean dbRestoreBackup() { return database.restoreBackup(); }
    public void dbPutFaction(String id, String name, int relation, String data) { database.putFaction(id, name, relation, data); }
    public String dbFaction(String id, int fallbackRelation) { return database.faction(id, fallbackRelation); }
    public String dbFactions() { return String.join("\n", database.factions()); }
    public String dbData(String kind, String id, String fallback) { return database.getData(kind, id, fallback); }
    public void dbPutData(String kind, String id, String value) { database.putData(kind, id, value); }

    public void zombiePathMode(String mode) { zombiePath.setMode(mode); }
    public String zombieRetarget(Object zombie) {
        if (zombie == null) return "no-zombie";
        try {
            double zx = ((Number) zombie.getClass().getMethod("getX").invoke(zombie)).doubleValue();
            double zy = ((Number) zombie.getClass().getMethod("getY").invoke(zombie)).doubleValue();
            double zz = ((Number) zombie.getClass().getMethod("getZ").invoke(zombie)).doubleValue();
            Object current = zombie.getClass().getMethod("getTarget").invoke(zombie);
            Object player = Class.forName("zombie.characters.IsoPlayer").getMethod("getInstance").invoke(null);
            Object body = ownBodies.nearestBody(zx, zy, zz, 12);
            if (body == null) return "";
            if (player != null) {
                double px = ((Number) player.getClass().getMethod("getX").invoke(player)).doubleValue();
                double py = ((Number) player.getClass().getMethod("getY").invoke(player)).doubleValue();
                double playerDistance = Math.hypot(px - zx, py - zy);
                double bodyDistance = Math.hypot(
                        ((Number) body.getClass().getMethod("getX").invoke(body)).doubleValue() - zx,
                        ((Number) body.getClass().getMethod("getY").invoke(body)).doubleValue() - zy);
                // Debug and live paths share the same rule: the closest living
                // target wins; companions no longer receive a hidden distance
                // bonus merely for following the player.
                if (playerDistance < bodyDistance) return "";
            }
            if (current == body) return "already";
            zombie.getClass().getMethod("setTarget", Class.forName("zombie.iso.IsoMovingObject")).invoke(zombie, body);
            zombie.getClass().getMethod("pathToCharacter", Class.forName("zombie.characters.IsoGameCharacter")).invoke(zombie, body);
            return "target=" + ownBodies.bodyId(body);
        } catch (Throwable error) {
            return "retarget-error=" + error.getClass().getSimpleName();
        }
    }

    public String zombiePathStatus() { return zombiePath.status(); }
    public boolean zombiePathAllows(String id, boolean crawling) { return zombiePath.ropeAllowed(id, crawling); }

    public String ownIdentity(String id) { return ownBodies.identitySummary(id); }
    public String ownBodyId(Object body) { return ownBodies.bodyId(body); }
    /** Lua-facing safe key: Java-side try/catch keeps a missing method from killing Kahlua pcall. */
    public String ownNpcKey(Object npc) { return ownBodies.npcKey(npc); }
    public int ownPersistIdentities() { return ownBodies.persistIdentities(); }
    public int ownLoadIdentities() { return ownBodies.loadIdentities(); }

    public String ownIdentitySnapshot() { return ownBodies.identitySnapshot(); }
    public int ownRestoreIdentities(String snapshot) { return ownBodies.restoreIdentities(snapshot); }

    public String ownSummary(String id) {
        var agent = ownLayer.agents().stream().filter(a -> a.id().equals(id)).findFirst().orElse(null);
        if (agent == null) return "";
        var tools = new StringBuilder();
        for (var tool : ownBodies.tools(id)) tools.append(tool.name()).append(';');
        var identity = ownBodies.identitySummary(id);
        return (identity.isEmpty() ? "" : identity + " ") + "id=" + id + " order=" + ownLayer.orderOf(id)
                + " task=" + agent.state().task()
                + " health=" + String.format(java.util.Locale.ROOT, "%.0f", agent.state().health())
                + " supplies=" + agent.supplies()
                + " profession=" + ownLayer.profession(id)
                + " pos=" + String.format(java.util.Locale.ROOT, "%.1f,%.1f,%.1f", agent.x(), agent.y(), agent.z())
                + " tools=" + tools;
    }

    public int ownActive() { return ownLayer.count(); }
    public int ownGroupCount() { return ownPopulation.groups().size(); }
    public String ownBaseDefensePlan(int armed, int unarmed, int windows) {
        var plan = personal.knox.npc.own.OwnBaseDefense.plan(armed, unarmed, windows);
        return "windows=" + plan.windows() + " reserve=" + plan.reserve()
                + " hidden=" + plan.hidden() + " withoutCover=" + plan.unarmedWithoutCover();
    }

    public String ownFactionKit(String faction) {
        var kit = personal.knox.npc.own.OwnNpcFactionKit.kit(faction,
                factionRanged, factionMelee, 0);
        return "weapon=" + kit.weapon() + " accessory=" + kit.accessory();
    }

    private volatile int factionRanged = 40;
    private volatile int factionMelee = 40;

    public void ownSetFactionChances(int ranged, int melee) {
        factionRanged = Math.max(0, Math.min(100, ranged));
        factionMelee = Math.max(0, Math.min(100 - factionRanged, melee));
        ownBodies.setFactionChances(factionRanged, factionMelee);
    }

    public String ownFactionChances() { return factionRanged + "/" + factionMelee; }

    public String ownFactionKitRoll(String faction, int roll) {
        return ownBodies.factionKitRoll(faction, roll);
    }
    public void ownGroupMission(String groupId, double x, double y, double z) {
        ownLayer.groupMission(groupId, x, y, z);
    }

    public String ownDamage(String id, double amount) {
        return ownLayer.damage(id, amount).type().name();
    }

    public String ownCommand(String id, String mode, double x, double y, double z) {
        String order = mode == null ? "" : mode.toUpperCase(java.util.Locale.ROOT);
        ownLayer.order(id, personal.knox.npc.own.OwnNpcOrder.valueOf(order), x, y);
        if ("FOLLOW".equals(order)) ownLayer.followTarget(x, y, z);
        applyOwnCommandNow();
        System.out.println("[PersonalKnox][own-command] id=" + id + " order=" + order);
        return id;
    }

    public int ownCommandAll(String mode, double x, double y, double z) {
        String order = mode == null ? "" : mode.toUpperCase(java.util.Locale.ROOT);
        var value = personal.knox.npc.own.OwnNpcOrder.valueOf(order);
        int count = 0;
        for (var agent : ownLayer.agents()) {
            // The player-facing "all" action is for the configured starting
            // party.  Issuing it to every materialised A-Life actor silently
            // turned an entire local population into one crowded formation.
            if (!personal.knox.npc.own.OwnNpcRuntimePolicy.isStartingCompanion(agent)) continue;
            ownLayer.order(agent.id(), value, x, y);
            count++;
        }
        if ("FOLLOW".equals(order)) ownLayer.followTarget(x, y, z);
        applyOwnCommandNow();
        System.out.println("[PersonalKnox][own-command] all=" + count + " order=" + order);
        return count;
    }

    /** Commands are user-visible: refresh formation and body paths without waiting for the 2s runtime cadence. */
    /**
     * Commands are user-visible: refresh formation and body paths without
     * waiting for the 2s runtime cadence.  A command must also show its first
     * locomotion step immediately: in-game tests and Lua callers read the
     * animator state right after ownCommand returns, with no game frame in
     * between, so the shared move()/animateLocomotion chain has to run here.
     */
    private void applyOwnCommandNow() {
        ownLayer.tick(0, Math.max(1, ownLayer.count() * 2));
        ownBodies.syncBudgeted(ownLayer);
        ownBodies.pulseLocomotion(ownLayer, Math.max(4, ownLayer.count()));
    }

    public String ownOrderMode(String id, String order, double x, double y) {
        return ownLayer.order(id, personal.knox.npc.own.OwnNpcOrder.valueOf(order.toUpperCase(java.util.Locale.ROOT)), x, y).agentId();
    }

    /** Leader identity is intentionally exposed for the isolated dev scenario only. */
    public String ownFollowLeaderOf(String id) { return ownLayer.followLeaderOf(id); }

    public void ownFollowTarget(double x, double y) { ownLayer.followTarget(x, y); }

    public void ownFollowTarget3(double x, double y, double z) { ownLayer.followTarget(x, y, z); }
    public void ownSetFollowSpacing(String profile) { ownLayer.setFollowSpacing(profile); }

    /**
     * Shared client-frame locomotion pulse for all materialised PersonalKnox
     * NPCs.  It refreshes the player party formation when present, then lets
     * the common body adapter advance a small fair budget of existing paths.
     */
    public int ownLocomotionPulse(Object player) {
        if (player == null) return 0;
        try {
            double x = ((Number) player.getClass().getMethod("getX").invoke(player)).doubleValue();
            double y = ((Number) player.getClass().getMethod("getY").invoke(player)).doubleValue();
            double z = ((Number) player.getClass().getMethod("getZ").invoke(player)).doubleValue();
            if (personal.knox.npc.own.OwnNpcRuntimePolicy.hasStartingCompanions(ownLayer.agents())) {
                ownLayer.followTarget(x, y, z);
                // Freshly restored/created companions persist task FOLLOW,
                // while commands are deliberately transient. Restore that
                // task to a live order before the generic resolver checks
                // orderOf(id); without this bridge the NPC is skipped as HOLD.
                ownLayer.refreshStartingCompanionTargets();
            }
            // The resolver serves both the player party and materialised
            // A-Life leader/follower relations.  Do not gate it on a player
            // party: an A-Life member must refresh when its squad leader
            // moves even in a world configured with zero start companions.
            ownBodies.refreshLiveFollowPoints(ownLayer);
            int moved = ownBodies.pulseLocomotion(ownLayer, 4);
            if (!Double.isFinite(lastFollowPulseX) || Math.hypot(x - lastFollowPulseX, y - lastFollowPulseY) >= 1.0) {
                lastFollowPulseX = x;
                lastFollowPulseY = y;
                var first = ownLayer.agents().stream().filter(agent -> agent.id().startsWith("debug#")).findFirst();
                if (first.isPresent()) {
                    var agent = first.get();
                    System.out.println("[PersonalKnox][follow-pulse] player=" + String.format(java.util.Locale.ROOT, "%.1f,%.1f,%.0f", x, y, z)
                            + " target=" + String.format(java.util.Locale.ROOT, "%.1f,%.1f", agent.targetX(), agent.targetY())
                            + " bodies=" + moved);
                }
            }
            return moved;
        } catch (ReflectiveOperationException ignored) {
            return 0;
        }
    }

    /** Backward-compatible Lua API name. */
    public int ownFollowPulse(Object player) { return ownLocomotionPulse(player); }

    public double ownTargetZ(String id) { return ownLayer.targetZ(id); }
    public String ownDismantleNearby(String id) { return ownBodies.dismantleNearby(id); }
    public String ownDismantlePlan(String id, String obstacle) { return ownBodies.plan(id, obstacle); }
    public String ownNearbyObstacle(String id) { return ownBodies.nearbyObstacle(id); }




    public String ownDismantleStart(String id) { return ownBodies.startDismantle(id); }
    public String ownDebugObstacle(String id) { return ownBodies.debugFindObstacle(id); }
    public String ownPosition(String id) { return ownBodies.position(id); }
    public String ownFactionPosition(int index) {
        int seen = 0;
        for (var agent : ownLayer.agents()) {
            if (!agent.id().startsWith("own-faction")) continue;
            if (seen++ == index) return ownBodies.position(agent.id());
        }
        return "";
    }
    public void ownSetStartingWeapon(String type) { ownBodies.setStartingWeapon(type); }
    public String ownStartingWeapon() { return ownBodies.startingWeapon(); }
    public String ownAutoEquip(String id) { return ownBodies.autoEquip(id); }
    public String ownDebugPlayerItem(Object player, String type) {
        if (player == null || type == null) return "no-player";
        try {
            Object inv = player.getClass().getMethod("getInventory").invoke(player);
            inv.getClass().getMethod("AddItem", String.class).invoke(inv, type);
            return type;
        } catch (Throwable error) { return "add-error=" + error.getClass().getSimpleName(); }
    }

    public String ownGiveWeapon(String id, Object player) { return ownBodies.giveWeaponFromPlayer(id, player); }
    public String ownLastWeapon(String id) { return ownBodies.lastWeapon(id); }

    public String ownEquipmentSnapshot() { return ownBodies.equipmentSnapshot(); }
    public void ownRestoreEquipment(String text) { ownBodies.restoreEquipment(text); }

    public String ownSetProfession(String id, String profession) {
        ownLayer.profession(id, profession);
        return ownLayer.profession(id);
    }

    public String ownProfession(String id) { return ownLayer.profession(id); }
    public String ownProfessions(String id) { return ownLayer.professions(id); }
    public String ownAssignProfessions(String id, String csv) { return ownLayer.assignProfessions(id, csv); }
    public String ownBlueprintStart(int width, int height) { return ownLayer.blueprintStart(width, height); }
    public String ownBlueprintTick(int workers) { return ownLayer.blueprintTick(workers); }
    public String ownBlueprintState() { return ownLayer.blueprintState(); }

    public String ownFarmTick(boolean water) { return ownLayer.farmTick(water); }
    public String ownFarmState() { return ownLayer.farmState(); }

    public String ownBaseSnapshot() { return ownLayer.baseSnapshot(); }
    public void ownRestoreBase(String text) { ownLayer.restoreBase(text); }

    public String ownBaseStock() { return ownLayer.baseStock(); }

    public String ownBaseProduce(String profession) { return ownLayer.baseProduce(profession); }
    public String ownBaseCook() { return ownLayer.cook(); }
    public String ownBaseDaily(int residents) { return ownLayer.baseDaily(residents); }
    public String ownBaseDefense() { return ownLayer.baseDefense(); }

    public String ownHealFromBase(String id) {
        if (ownLayer.agent(id) == null) return "no-agent";
        String healed = ownLayer.healWounded();
        if (healed.startsWith("healed")) ownLayer.heal(id, 0.5);
        return healed;
    }

    public String ownBaseHeal() { return ownLayer.healWounded(); }
    public String ownBaseTake(int food, int water, int meds) { return ownLayer.takeStock(food, water, meds); }
    public String ownBaseScavenge(int roll) { return ownLayer.scavenge(roll); }
    public String ownBaseCraftAmmo() { return ownLayer.craftAmmo(); }
    public String ownBaseBoilWater() { return ownLayer.boilWater(); }
    public String ownBaseFish() { return ownLayer.fish(); }
    public String ownBaseHunt() { return ownLayer.hunt(); }
    public String ownBaseLaundry() { return ownLayer.laundry(); }
    public String ownBaseRepair() { return ownLayer.repair(); }
    public String ownBaseAlarm(int level) { return ownLayer.alarm(level); }
    public String ownBaseJournal() { return ownLayer.journalText(); }
    public String ownBaseOps() { return ownLayer.baseOps(); }
    public int[] ownGuardShifts(int guards, int shifts) { return personal.knox.npc.own.OwnNpcLayer.guardShifts(guards, shifts); }
    public int ownConstructionMaterials(int w, int h) { return ownLayer.constructionMaterials(w, h); }
    public int ownPurifyWater(int raw) { return ownLayer.purifyWater(raw); }
    public int ownFishYield(boolean rod) { return ownLayer.fishYield(rod); }
    public int ownHuntYield(boolean rifle) { return ownLayer.huntYield(rifle); }
    public int ownStorageCap(String type) { return ownLayer.storageCap(type); }
    public int ownGeneratorHours(int fuel) { return ownLayer.generatorHours(fuel); }
    public int ownVehicleFuelCost(int km) { return ownLayer.vehicleFuelCost(km); }
    public String ownEquipmentTemplate(String profession) { return ownLayer.equipmentTemplate(profession); }
    public String ownBaseRule(String key, int value) { return ownLayer.rule(key, value); }
    public String ownBaseRules() { return ownLayer.rules(); }
    public int ownBaseRuleCount() { return ownLayer.ruleCount(); }
    public String ownBaseSleep() { return ownLayer.sleep(); }
    public String ownBaseShower() { return ownLayer.shower(); }
    public String ownBaseFortifyWindow() { return ownLayer.fortifyWindow(); }
    public String ownBaseWatchtower() { return ownLayer.watchtower(); }
    public String ownBaseRadio() { return ownLayer.radioBroadcast(); }
    public String ownBaseTrade() { return ownLayer.trade(); }
    public String ownBaseTrain() { return ownLayer.train(); }
    public String ownBaseGuardDuty() { return ownLayer.guardDuty(); }
    public String ownBaseRepairClothing() { return ownLayer.repairClothing(); }
    public String ownBaseCookRecipe() { return ownLayer.cookRecipe(); }
    public String ownBuildFacility(String kind) { return ownLayer.buildFacility(kind); }
    public String ownFacilities() { return ownLayer.facilities(); }
    public String ownFacilityOutput() { return ownLayer.facilityOutput(); }
    public String ownFacilityTick() { return ownLayer.facilityTick(); }
    public String ownAlarmTick() { return ownLayer.alarmTick(); }
    public String ownAddWounded(int count) { return ownLayer.addWounded(count); }
    public String ownRotateWounded() { return ownLayer.rotateWounded(); }
    public String ownAssignMedic(boolean value) { return ownLayer.assignMedic(value); }
    public String ownGuardShift(int shift) { return ownLayer.guardShift(shift); }
    public String ownClearJournal() { return ownLayer.clearJournal(); }
    public String ownDemolishFacility(String kind) { return ownLayer.demolishFacility(kind); }
    public int ownFacilityCount() { return ownLayer.facilityCount(); }
    public String ownBaseStatus() { return ownLayer.baseStatus(); }
    public int ownFacilityCost(String kind) { return ownLayer.facilityCost(kind); }
    public String ownFacilityUpgrade(String kind) { return ownLayer.facilityUpgrade(kind); }
    public String ownFacilityList() { return ownLayer.facilityList(); }
    public String ownBaseReport() { return ownLayer.baseReport(); }
    public String ownAlifeAdvanced() {
        var template = personal.knox.alife.AlifeFactionRoster.find("patrol");
        var identity = personal.knox.alife.AlifeFactionIdentity.of("f1", template, 10);
        var tactics = personal.knox.alife.AlifeTactics.plan(8, 1, 60, 6, true);
        var radio = new personal.knox.alife.AlifeRadioChannel();
        radio.call("patrol", 3, 10);
        var aftermath = personal.knox.alife.AlifeAftermath.from(personal.knox.alife.AlifeBattle.resolve(8, 6, 10, 8, 7), 3);
        return "identity=" + identity.templateId() + " greeting=" + identity.greeting()
                + " tactics=" + tactics.stance() + " radio=" + radio.reinforcement(3, 10,
                personal.knox.alife.AlifeReinforcement.Kind.WALK)
                + " bodies=" + aftermath.bodies() + " loot=" + aftermath.food();
    }

    public String ownAlifeCampaign(int day, int seed) { return alife.campaignDay(day, seed, 8, 6, 10, "outpost1"); }

    public String ownAlifePolicy() {
        var encounter = personal.knox.alife.AlifeEncounterPolicy.decide(60, 30, true, 50);
        var regroup = personal.knox.alife.AlifeRegroup.plan(8, 3, 25, 0, 0);
        var reinforcement = personal.knox.alife.AlifeReinforcement.plan(120, true, false);
        var editor = new personal.knox.alife.AlifeSquadEditor("s1", "jacket", "rifle", "aggressive", "neutral");
        return "encounter=" + encounter + " retreat=" + regroup.retreat()
                + " ready=" + regroup.ready() + " reinforce=" + reinforcement.kind()
                + " editor=" + (personal.knox.alife.AlifeSquadEditor.parse(editor.export()) != null);
    }

    public String ownAlifePatrol() {
        return personal.knox.alife.AlifePatrolPlanner.summary(0, 0, 12) + " "
                + personal.knox.alife.AlifeSituation.summary(3);
    }

    public String ownAlifeOperation(int roll) {
        var log = new personal.knox.alife.AlifeEncounterLog(16);
        var radio = new personal.knox.alife.AlifeRadioSilence();
        radio.silence("outpost1", 1, 2);
        var result = personal.knox.alife.AlifeOperation.run(8, 6, 10, 8, roll, 2,
                "marauders", log, radio, "outpost1");
        return "winner=" + result.winner() + " loss=" + result.attackerLoss()
                + " wounded=" + result.wounded() + " retreat=" + result.retreat()
                + " " + result.radio() + " " + log.summary();
    }

    public String ownAlifeCoreDemo() {
        var squad = new personal.knox.alife.Squad("s1", "patrol", 8, 90, 4,
                personal.knox.alife.Squad.Task.PATROL, 0, 0, 0, 10, 10);
        var state = personal.knox.alife.AlifeSquadState.from(squad, "leader").route(5, 5).withMorale(80);
        var battle = personal.knox.alife.AlifeBattle.resolve(8, 6, 10, 8, 7);
        var log = new personal.knox.alife.AlifeEncounterLog(16);
        log.add(1, "marauders", 4, 4, "seen");
        var radio = new personal.knox.alife.AlifeRadioSilence();
        radio.silence("outpost1", 1, 2);
        return "leader=" + state.leader() + " route=" + state.route().size()
                + " winner=" + battle.winner() + " loss=" + battle.attackerLoss()
                + " encounters=" + log.size() + " roster=" + personal.knox.alife.AlifeFactionRoster.count()
                + " " + personal.knox.alife.AlifeLod.summary(4, 120, 10, 2)
                + " silent=" + radio.silent("outpost1", 2);
    }

    public String ownBaseHelp() { return ownLayer.baseHelp(); }
    public String ownResetBase() { return ownLayer.resetBase(); }
    public String ownBaseNap() { return ownLayer.nap(); }
    public String ownBaseCoffee() { return ownLayer.coffee(); }
    public String ownBaseRead() { return ownLayer.read(); }
    public String ownBaseMusic() { return ownLayer.music(); }
    public String ownBaseCards() { return ownLayer.cards(); }
    public String ownBaseShave() { return ownLayer.shave(); }
    public String ownBaseStretch() { return ownLayer.stretch(); }
    public String ownBaseCleanWeapon() { return ownLayer.cleanWeapon(); }
    public String ownBaseInspectArmor() { return ownLayer.inspectArmor(); }
    public String ownBasePlanDay() { return ownLayer.planDay(); }

    public boolean ownHasProfession(String profession) {
        if (profession == null) return false;
        for (var agent : ownLayer.agents())
            if (ownLayer.hasProfession(agent.id(), profession)) return true;
        return false;
    }

    public String ownBaseStaffing(int total, String priority) {
        var assignments = personal.knox.npc.own.OwnBaseStaffing.plan(total,
                personal.knox.npc.own.OwnBaseStaffing.parse(priority));
        var out = new StringBuilder();
        for (var assignment : assignments) out.append(assignment.profession()).append('=')
                .append(assignment.count()).append(';');
        return out.toString();
    }

    public String ownAlertPhrase(int roll) { return personal.knox.npc.own.OwnNpcAlert.phrase(roll); }

    public int ownArmedCount() { return ownBodies.armedCount(); }

    public int ownHolsterAll() {
        int count = 0;
        for (var agent : ownLayer.agents()) if (ownBodies.holster(agent.id()).startsWith("holstered ")) count++;
        return count;
    }

    public String ownAutoWeapon(String id, boolean threat) { return ownBodies.autoWeapon(id, threat); }

    public String ownHolster(String id) { return ownBodies.holster(id); }
    public String ownDraw(String id) { return ownBodies.draw(id); }
    public int ownDrawAll() {
        int count = 0;
        for (var agent : ownLayer.agents()) {
            if (ownBodies.draw(agent.id()).startsWith("drawn ")) count++;
        }
        return count;
    }

    public String ownGiveClothing(String id, Object player) { return ownBodies.giveClothingFromPlayer(id, player); }

    public String ownGiveItem(String id, Object player, String type) {
        return ownBodies.giveItemFromPlayer(id, player, type);
    }

    public String ownInventory(String id) { return ownBodies.inventorySummary(id); }
    public String ownEat(String id) {
        String result = ownBodies.consumeFood(id);
        if (result.startsWith("ate ")) {
            ownLayer.relieve(id, 0.5, 0);
            ownLayer.consumeSupply(id, 1);
        }
        System.out.println("[PersonalKnox][own-eat] " + id + " " + result + " needs=" + ownLayer.needs(id));
        return result;
    }

    public String ownDrink(String id) {
        String result = ownBodies.consumeDrink(id);
        if (result.startsWith("drank ")) {
            ownLayer.relieve(id, 0, 0.5);
            ownLayer.consumeSupply(id, 1);
        }
        System.out.println("[PersonalKnox][own-drink] " + id + " " + result + " needs=" + ownLayer.needs(id));
        return result;
    }

    public String ownNeeds(String id) { return ownLayer.needs(id); }
    public double ownHealth(String id) {
        var agent = ownLayer.agent(id);
        return agent == null ? 0 : agent.state().health();
    }
    public int ownSupplies(String id) { return ownLayer.supplies(id); }
    public String ownSupplyState(String id) { return ownBodies.supplyState(id, ownLayer); }
    public String ownBandage(String id) {
        String result = ownBodies.consumeBandage(id);
        if (result.startsWith("bandaged ")) ownLayer.heal(id, 15);
        System.out.println("[PersonalKnox][own-bandage] " + id + " " + result + " " + ownLayer.needs(id));
        return result;
    }

    public String ownDebugPlaceLoot(String id) { return ownBodies.debugPlaceLoot(id); }
    public String ownDebugLoot(String id) { return ownBodies.debugLoot(id, ownLayer); }
    public void ownDebugSupplies(String id, int amount) { ownLayer.debugSetSupplies(id, amount); }
    public void ownDebugSetNeeds(String id, double hunger, double thirst) { ownLayer.debugSetNeeds(id, hunger, thirst); }
    public String ownDebugItem(String id, String type) {
        Object body = ownBodies.body(id);
        if (body == null) return "no-body";
        try {
            Object inv = body.getClass().getMethod("getInventory").invoke(body);
            inv.getClass().getMethod("AddItem", String.class).invoke(inv, type);
            return type;
        } catch (Throwable error) { return "add-error=" + error.getClass().getSimpleName(); }
    }

    public String ownWeaponSlots(String id) { return ownBodies.weaponSlots(id); }

    public String ownPrimaryItem(String id) {
        Object body = ownBodies.body(id);
        if (body == null) return "";
        try {
            Object item = body.getClass().getMethod("getPrimaryHandItem").invoke(body);
            return item == null ? "" : String.valueOf(item.getClass().getMethod("getFullType").invoke(item));
        } catch (Throwable error) { return ""; }
    }

    public String ownDismantleTick(String id, double seconds) { return ownBodies.tickDismantle(id, seconds); }



    public String ownBodyTools(String id) {
        var tools = ownBodies.tools(id);
        var text = new StringBuilder();
        for (var tool : tools) text.append(tool.name()).append(';');
        return text.toString();
    }


    public String ownTargetZSnapshot() {
        return personal.knox.npc.own.OwnNpcTargetZCodec.encode(ownLayer.targetZMap());
    }

    public int ownTargetZRestore(String text) {
        ownLayer.restoreTargetZ(personal.knox.npc.own.OwnNpcTargetZCodec.decode(text));
        return ownLayer.targetZMap().size();
    }



    public String ownOrder(String id, double x, double y) {
        return ownLayer.order(id, x, y).agentId();
    }

    private static String alifeTask(personal.knox.npc.NpcState.Task task) {
        return switch (task) {
            case FOLLOW, GUARD -> "REGROUP";
            case WORK, LOOT -> "SCAVENGE";
            case REST, IDLE -> "HOLD";
            case FIGHT -> "RAID";
            case FLEE -> "TRAVEL";
        };
    }

    public int ownTick(double hours, int budget) {
        int events = ownLayer.tick(hours, budget).size();
        for (var agent : ownLayer.agents()) {
            alifeSquad(agent.id(), agent.factionId(), 1, agent.state().health(), agent.supplies(),
                    alifeTask(agent.state().task()), agent.x(), agent.y(), agent.z(),
                    agent.targetX(), agent.targetY());
        }
        return events;
    }


    public String ownRuntimeTick(Object player, int members, int bodyLimit, int moveBudget, double radius) {
        return ownRuntimeTick(player, members, bodyLimit, moveBudget, radius, true);
    }

    public String ownRuntimeTick(Object player, int members, int bodyLimit, int moveBudget, double radius,
                                 boolean zombieAggroEnabled) {
        return ownRuntimeTick(player, members, bodyLimit, moveBudget, radius, zombieAggroEnabled, 2);
    }

    public String ownRuntimeTick(Object player, int members, int bodyLimit, int moveBudget, double radius,
                                 boolean zombieAggroEnabled, int spawnBudget) {
        if (player == null) return "no-player";
        try {
            double px = ((Number) player.getClass().getMethod("getX").invoke(player)).doubleValue();
            double py = ((Number) player.getClass().getMethod("getY").invoke(player)).doubleValue();
            double pz = ((Number) player.getClass().getMethod("getZ").invoke(player)).doubleValue();
            ownBodies.setActiveBodyLimit(Math.max(1, bodyLimit));
            ownBodies.setSpawnBudget(spawnBudget);
            // Starting companions are already concrete agents.  Promoting a
            // second player-squad for them duplicates bodies and work every tick.
            if (personal.knox.npc.own.OwnNpcRuntimePolicy.hasStartingCompanions(ownLayer.agents())) {
                if (ownPopulation.group("player-squad") != null) ownPopulation.remove("player-squad");
            } else {
                ownGroup("player-squad", "own", Math.max(1, members), px, py);
            }
            ownSync(px, py, radius, Math.max(1, bodyLimit));
            ownFollowTarget3(px, py, pz);
            double elapsedHours = 0;
            try {
                Object gameTime = Class.forName("zombie.GameTime").getMethod("getInstance").invoke(null);
                double hours = ((Number) gameTime.getClass().getMethod("getWorldAgeHours").invoke(gameTime)).doubleValue();
                elapsedHours = ownGameClock.elapsed(player, hours);
            } catch (ReflectiveOperationException ignored) { }
            ownTick(elapsedHours, 32);
            ownBodies.setMoveBudget(Math.max(1, Math.min(64, moveBudget)));
            int bodies = ownBodies.syncBudgeted(ownLayer);
            ownBodies.retargetZombies(zombieAggroEnabled);
            return "active=" + ownLayer.count() + " bodies=" + bodies;
        } catch (ReflectiveOperationException error) {
            return "player-probe-failed=" + error.getClass().getSimpleName();
        }
    }

    public int ownBodiesSync() { return ownBodies.sync(ownLayer); }
    public void ownSetMoveBudget(int value) { ownBodies.setMoveBudget(value); }
    public void ownSetSpawnBudget(int value) { ownBodies.setSpawnBudget(value); }
    public void ownSetSyncBudget(int value) { ownBodies.setSyncBudgetMs(value); }
    public void ownSetBodyAdmissionInterval(int value) { ownBodies.setBodyAdmissionIntervalMs(value); }
    public void ownSetAlertChatterFrequency(int value) { ownBodies.setAlertChatterFrequency(value); }
    public int ownRetargetZombies(boolean enabled) { return ownBodies.retargetZombies(enabled); }
    public void ownSetIdentityRussianFirst(boolean value) { ownBodies.setPreferRussianNames(value); }
    public double ownCombatDamage(int weaponLevel, int skill, int condition, int conditionMax, boolean ranged) {
        return personal.knox.npc.own.OwnNpcCombat.damage(weaponLevel, skill, condition, conditionMax, ranged);
    }

    public double ownCombatRange(int remoteRange, boolean scope, String weather) {
        return personal.knox.npc.own.OwnNpcCombat.engagementRange(remoteRange, scope, weather);
    }

    public String ownRetreatPoint(double x, double y, double ex, double ey, double desired) {
        var point = personal.knox.npc.own.OwnNpcCombat.retreatPoint(x, y, ex, ey, desired, 2);
        return String.format(java.util.Locale.ROOT, "x=%.2f,y=%.2f", point.x(), point.y());
    }

    public String ownBaseSet(double x, double y, double z) { return ownLayer.setBase(x, y, z); }
    public String ownBaseSummary() { return ownLayer.baseSummary(); }
    public int ownBaseGuardAll() { return ownLayer.guardBase(); }

    private Object debugZombie;
    private final java.util.List<Object> debugZombies = new java.util.ArrayList<>();

    public int ownGiveItems(String id, Object player) {
        Object body = ownBodies.body(id);
        if (body == null || player == null) return 0;
        try {
            Object from = body.getClass().getMethod("getInventory").invoke(body);
            Object to = player.getClass().getMethod("getInventory").invoke(player);
            Object items = from.getClass().getMethod("getItems").invoke(from);
            int size = (int) items.getClass().getMethod("size").invoke(items);
            int moved = 0;
            for (int i = size - 1; i >= 0; i--) {
                Object item = items.getClass().getMethod("get", int.class).invoke(items, i);
                if (item == null) continue;
                Object added = to.getClass().getMethod("AddItem",
                        Class.forName("zombie.inventory.InventoryItem")).invoke(to, item);
                if (added != null) {
                    from.getClass().getMethod("Remove",
                            Class.forName("zombie.inventory.InventoryItem")).invoke(from, item);
                    moved++;
                }
            }
            return moved;
        } catch (Throwable error) { return 0; }
    }

    public String ownDebugEquip(String id, String type, int ammo) {
        Object body = ownBodies.body(id);
        if (body == null) return "no-body";
        try {
            Object inventory = body.getClass().getMethod("getInventory").invoke(body);
            Object item = inventory.getClass().getMethod("AddItem", String.class).invoke(inventory, type);
            body.getClass().getMethod("setPrimaryHandItem", Class.forName("zombie.inventory.InventoryItem"))
                    .invoke(body, item);
            item.getClass().getMethod("setCurrentAmmoCount", int.class).invoke(item, ammo);
            return "equipped=" + type + " ammo=" + ammo;
        } catch (Throwable error) { return "equip-failed=" + error.getClass().getSimpleName(); }
    }

    public int ownDebugAmmo(String id) {
        Object body = ownBodies.body(id);
        if (body == null) return -1;
        try {
            Object item = body.getClass().getMethod("getPrimaryHandItem").invoke(body);
            if (item == null) return -1;
            return ((Number) item.getClass().getMethod("getCurrentAmmoCount").invoke(item)).intValue();
        } catch (Throwable error) { return -1; }
    }

    public String ownDebugZombie(String id) {
        Object body = ownBodies.body(id);
        if (body == null) return "no-body";
        try {
            // A dev probe must never repurpose (and later delete) a zombie that
            // belongs to the loaded save.  Always create an explicitly-owned
            // actor and register it through the same cell/square path as a
            // materialised NPC so the normal B42 update loop can see it.
            ownDebugZombieClear();
            Object world = Class.forName("zombie.iso.IsoWorld").getField("instance").get(null);
            Object cell = world.getClass().getMethod("getCell").invoke(world);
            Object square = body.getClass().getMethod("getCurrentSquare").invoke(body);
            float x = ((Number) body.getClass().getMethod("getX").invoke(body)).floatValue() + 0.6f;
            float y = ((Number) body.getClass().getMethod("getY").invoke(body)).floatValue();
            float z = ((Number) body.getClass().getMethod("getZ").invoke(body)).floatValue();
            Object zombie = createRegisteredDebugZombie(cell, square, x, y, z);
            debugZombie = zombie;
            debugZombies.add(zombie);
            return "zombie=created registered=true health=" + zombieHealth();
        } catch (Throwable error) {
            System.out.println("[PersonalKnox][own-combat] spawn failed: " + error);
            return "zombie-failed=" + error.getClass().getSimpleName();
        }
    }

    public double ownDebugZombieHealth() { return zombieHealth(); }

    /** Spawns a ring of fresh zombies around the body for melee-sweep verification. */
    public String ownDebugZombieGroup(String id, int count) {
        Object body = ownBodies.body(id);
        if (body == null) return "no-body";
        if (count < 1 || count > 8) return "count-invalid=" + count;
        ownDebugZombieClear();
        try {
            Object world = Class.forName("zombie.iso.IsoWorld").getField("instance").get(null);
            Object cell = world.getClass().getMethod("getCell").invoke(world);
            float bx = ((Number) body.getClass().getMethod("getX").invoke(body)).floatValue();
            float by = ((Number) body.getClass().getMethod("getY").invoke(body)).floatValue();
            float bz = ((Number) body.getClass().getMethod("getZ").invoke(body)).floatValue();
            Object square = body.getClass().getMethod("getCurrentSquare").invoke(body);
            for (int i = 0; i < count; i++) {
                double angle = Math.PI * 2 * i / count;
                Object zombie = createRegisteredDebugZombie(cell, square,
                        (float) (bx + 0.7 * Math.cos(angle)),
                        (float) (by + 0.7 * Math.sin(angle)), bz);
                debugZombies.add(zombie);
            }
            debugZombie = debugZombies.get(0);
            return "zombies=" + debugZombies.size() + " health=" + zombieHealth();
        } catch (Throwable error) {
            System.out.println("[PersonalKnox][own-combat] group spawn failed: " + error);
            return "group-failed=" + error.getClass().getSimpleName();
        }
    }

    public String ownDebugZombieGroupHealth() {
        if (debugZombies.isEmpty()) return "count=0";
        var text = new StringBuilder("count=").append(debugZombies.size());
        for (int i = 0; i < debugZombies.size(); i++) {
            double health = -1;
            try {
                health = ((Number) debugZombies.get(i).getClass().getMethod("getHealth")
                        .invoke(debugZombies.get(i))).doubleValue();
            } catch (Throwable ignored) { }
            text.append(" z").append(i).append("=").append(String.format(java.util.Locale.ROOT, "%.1f", health));
        }
        return text.toString();
    }

    public String ownDebugZombieTarget(String id) {
        if (debugZombie == null) return "no-zombie";
        String result = zombieRetarget(debugZombie);
        try {
            Object target = debugZombie.getClass().getMethod("getTarget").invoke(debugZombie);
            ownBodies.markZombieThreat(debugZombie);
            return result + " target=" + ownBodies.bodyId(target) + " expected=" + id;
        } catch (Throwable error) { return "target-probe-failed=" + error.getClass().getSimpleName(); }
    }

    public String ownDebugZombieThreatTick() {
        if (debugZombie == null) return "no-zombie";
        ownBodies.retargetZombies(true);
        ownBodies.sync(ownLayer);
        return ownBodies.debugThreatSummary(debugZombie);
    }

    public int ownDebugKillZombie() {
        if (debugZombie == null) return 0;
        try {
            debugZombie.getClass().getMethod("setHealth", float.class).invoke(debugZombie, 0f);
            return 1;
        } catch (Throwable error) { return 0; }
    }

    public int ownCleanCorpses(double radius) {
        Object player = getSpecificPlayerForCorpse();
        if (player == null) return 0;
        try {
            double px = ((Number) player.getClass().getMethod("getX").invoke(player)).doubleValue();
            double py = ((Number) player.getClass().getMethod("getY").invoke(player)).doubleValue();
            Object cell = player.getClass().getMethod("getCell").invoke(player);
            @SuppressWarnings("unchecked")
            var zombies = (java.util.List<Object>) cell.getClass().getMethod("getZombieList").invoke(cell);
            int removed = 0;
            for (int i = zombies.size() - 1; i >= 0 && removed < 32; i--) {
                Object zombie = zombies.get(i);
                if (zombie == null) continue;
                try {
                    boolean dead = (boolean) zombie.getClass().getMethod("isDead").invoke(zombie);
                    if (!dead) continue;
                    double x = ((Number) zombie.getClass().getMethod("getX").invoke(zombie)).doubleValue();
                    double y = ((Number) zombie.getClass().getMethod("getY").invoke(zombie)).doubleValue();
                    if (Math.hypot(x - px, y - py) > radius) continue;
                    zombie.getClass().getMethod("removeFromWorld").invoke(zombie);
                    zombie.getClass().getMethod("removeFromSquare").invoke(zombie);
                    zombies.remove(i);
                    removed++;
                } catch (Throwable ignored) { }
            }
            return removed;
        } catch (Throwable error) { return 0; }
    }

    private Object getSpecificPlayerForCorpse() {
        try { return Class.forName("zombie.characters.IsoPlayer").getMethod("getInstance").invoke(null); }
        catch (Throwable ignored) { return null; }
    }

    public int ownDebugZombieClear() {
        int removed = 0;
        var owned = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<Object, Boolean>());
        owned.addAll(debugZombies);
        if (debugZombie != null) owned.add(debugZombie);
        for (Object zombie : owned) if (removeDebugZombie(zombie)) removed++;
        debugZombies.clear();
        debugZombie = null;
        return removed;
    }

    /**
     * Creates a zombie which is visible to both B42's zombie list and its
     * moving-object update pass.  A bare entry in getZombieList() is not a
     * valid simulation actor: it can be retargeted by our code yet never run
     * the engine attack state machine.
     */
    private static Object createRegisteredDebugZombie(Object cell, Object square, float x, float y, float z)
            throws ReflectiveOperationException {
        Class<?> zombieClass = Class.forName("zombie.characters.IsoZombie");
        Object zombie = zombieClass.getConstructor(Class.forName("zombie.iso.IsoCell")).newInstance(cell);
        zombieClass.getMethod("setX", float.class).invoke(zombie, x);
        zombieClass.getMethod("setY", float.class).invoke(zombie, y);
        zombieClass.getMethod("setZ", float.class).invoke(zombie, z);
        zombieClass.getMethod("setCurrentSquare", Class.forName("zombie.iso.IsoGridSquare")).invoke(zombie, square);
        zombieClass.getMethod("setHealth", float.class).invoke(zombie, 100f);
        Object zombieList = cell.getClass().getMethod("getZombieList").invoke(cell);
        zombieList.getClass().getMethod("add", Object.class).invoke(zombieList, zombie);
        cell.getClass().getMethod("addMovingObject", Class.forName("zombie.iso.IsoMovingObject")).invoke(cell, zombie);
        @SuppressWarnings("unchecked")
        var moving = (java.util.Collection<Object>) square.getClass().getMethod("getMovingObjects").invoke(square);
        if (!moving.contains(zombie)) moving.add(zombie);
        try { zombieClass.getMethod("setSceneCulled", boolean.class).invoke(zombie, false); }
        catch (Throwable ignored) { }
        try {
            Class<?> models = Class.forName("zombie.core.skinnedmodel.ModelManager");
            models.getMethod("Add", Class.forName("zombie.characters.IsoGameCharacter"))
                    .invoke(models.getField("instance").get(null), zombie);
        } catch (Throwable ignored) { }
        return zombie;
    }

    private static boolean removeDebugZombie(Object zombie) {
        if (zombie == null) return false;
        try {
            zombie.getClass().getMethod("setTarget", Class.forName("zombie.iso.IsoMovingObject"))
                    .invoke(zombie, new Object[]{null});
            zombie.getClass().getMethod("setHealth", float.class).invoke(zombie, 0f);
            Object cell = zombie.getClass().getMethod("getCell").invoke(zombie);
            if (cell != null) {
                Object list = cell.getClass().getMethod("getZombieList").invoke(cell);
                list.getClass().getMethod("remove", Object.class).invoke(list, zombie);
            }
            zombie.getClass().getMethod("removeFromWorld").invoke(zombie);
            zombie.getClass().getMethod("removeFromSquare").invoke(zombie);
            return true;
        } catch (Throwable ignored) { return false; }
    }

    public String ownDebugAttack(String id) {
        ownBodies.debugAttack(id);
        return "health=" + zombieHealth();
    }

    private double zombieHealth() {
        if (debugZombie == null) return -1;
        try {
            return ((Number) debugZombie.getClass().getMethod("getHealth").invoke(debugZombie)).doubleValue();
        } catch (Throwable error) { return -1; }
    }

    public String ownRemove(String id) {
        if (id == null || id.isBlank()) throw new IllegalArgumentException("Invalid own NPC id");
        ownLayer.remove(id);
        ownBodies.sync(ownLayer);
        return id;
    }

    public String ownDebugSpawn(double x, double y, double z) {
        return debugSpawn(x, y, z, true);
    }

    private String debugSpawn(double x, double y, double z, boolean syncBodies) {
        var event = ownLayer.debugSpawn(x, y, z);
        ownBodies.pinBody(event.agentId());
        ownLayer.order(event.agentId(), personal.knox.npc.own.OwnNpcOrder.FOLLOW, x + 3, y);
        ownLayer.followTarget(x, y);
        if (syncBodies) ownBodies.syncBudgeted(ownLayer);
        return event.agentId();
    }

    public float gameFps() {
        try {
            return Class.forName("zombie.GameWindow").getField("averageFPS").getFloat(null);
        } catch (Throwable ignored) { return -1f; }
    }

    public String ownBodyPosition(String id) {
        var body = ownBodies.body(id);
        if (body == null) return "";
        try {
            return String.format(java.util.Locale.ROOT, "%.3f,%.3f,%.3f",
                    ((Number) body.getClass().getMethod("getX").invoke(body)).doubleValue(),
                    ((Number) body.getClass().getMethod("getY").invoke(body)).doubleValue(),
                    ((Number) body.getClass().getMethod("getZ").invoke(body)).doubleValue());
        } catch (Throwable ignored) { return ""; }
    }

    public boolean ownBodyMoving(String id) {
        var body = ownBodies.body(id);
        if (body == null) return false;
        try {
            Object value = body.getClass().getMethod("getVariableBoolean", String.class).invoke(body, "bMoving");
            if (Boolean.TRUE.equals(value)) return true;
        } catch (Throwable ignored) { }
        try {
            Object value = body.getClass().getMethod("isMoving").invoke(body);
            return Boolean.TRUE.equals(value);
        } catch (Throwable ignored) { return false; }
    }

    public double ownBodyDistance(String id) {
        var body = ownBodies.body(id);
        var agent = ownLayer.agent(id);
        if (body == null || agent == null) return -1;
        try {
            double bx = ((Number) body.getClass().getMethod("getX").invoke(body)).doubleValue();
            double by = ((Number) body.getClass().getMethod("getY").invoke(body)).doubleValue();
            return Math.hypot(bx - agent.x(), by - agent.y());
        } catch (Throwable ignored) { return -1; }
    }

    public int ownDebugBodySync() { return ownBodies.sync(ownLayer); }
    public String ownCreateCompanion(Object player) {
        return createCompanion(player, true);
    }

    private String createCompanion(Object player, boolean syncBodies) {
        double[] p=personal.knox.npc.own.OwnNpcBodyAdapter.spawnPosition(player, ownLayer.count());
        String id=debugSpawn(p[0],p[1],p[2], syncBodies);
        ownLayer.order(id,personal.knox.npc.own.OwnNpcOrder.FOLLOW,p[0],p[1]);
        ownLayer.followTarget(p[0],p[1],p[2]);
        if (syncBodies) ownBodies.sync(ownLayer);
        return id;
    }
    public boolean ownBodyReady(String id) { return ownBodies.ready(id); }
    public String ownBodyInspect(String id) { return ownBodies.inspect(id); }
    /**
     * Launcher-scenario-only read-only navigation snapshot.  It deliberately
     * does not enumerate squares, zombies, or paths: it reports only state
     * already cached by the NPC controller for diagnosing a stalled body.
     */
    public String ownDevNavigationInspectAll() {
        if (!DevScenarioGate.enabled()) return "dev-navigation=disabled";
        return ownBodies.navigationSummary(ownLayer);
    }
    /** Live walk/run evidence (animator state, intent, active clip) for in-game tests. */
    public String ownBodyLocomotion(String id) { return ownBodies.locomotionSummary(id); }
    /** Per-companion locomotion evidence, sorted by id for reproducible dev logs. */
    public String ownPartyLocomotion() { return ownBodies.partyLocomotionSummary(); }
    /** Java acceptance predicate for the walk-clip regression test. */
    public boolean ownWalkClipActive(String id) { return ownBodies.walkClipActive(id); }
    /** Dev/game adapter hook: the real IsoPlayer body for an own agent, or null. */
    public Object ownBodyObject(String id) { return ownBodies.body(id); }
    /** Lua-facing safe resolve: Java try/catch keeps missing methods from killing pcall. */
    public Object ownNpcBody(Object npc) { return ownBodies.npcBody(npc); }

    public String ownBodyWorn(String id) { return ownBodies.worn(id); }


    public String ownStartCompanions(Object player, int fallbackCount) {
        if (player == null || fallbackCount < 0 || fallbackCount > 4)
            throw new IllegalArgumentException("Invalid starting companion request");
        int count = ownCompanionTraitCount(player);
        if (count == 0) count = fallbackCount;
        var ids = new java.lang.StringBuilder();
        for (int i = 0; i < count; i++) {
            String id = createCompanion(player, false);
            if (id == null || id.isBlank()) break;
            ids.append(id).append(';');
        }
        // A four-person start must not force four full, synchronous body passes
        // during world loading.  The regular bounded runtime completes any
        // remaining bodies on following ticks.
        ownBodies.syncBudgeted(ownLayer);
        return ids.toString();
    }

    public int ownCompanionTraitCount(Object player) {
        if (player == null) return 0;
        try {
            Object traits = player.getClass().getMethod("getCharacterTraits").invoke(player);
            Object map = traits.getClass().getMethod("getTraits").invoke(traits);
            int count = 0;
            for (var entry : ((java.util.Map<?, ?>) map).entrySet()) {
                if (!Boolean.TRUE.equals(entry.getValue())) continue;
                String name = String.valueOf(entry.getKey().getClass().getMethod("getName").invoke(entry.getKey()));
                int marker = name.toLowerCase(java.util.Locale.ROOT).indexOf("companions");
                if (marker < 0) continue;
                String suffix = name.substring(marker + "Companions".length());
                try {
                    int value = Integer.parseInt(suffix);
                    if (value >= 1 && value <= 4) count = Math.max(count, value);
                } catch (NumberFormatException ignored) { }
            }
            return count;
        } catch (Throwable ignored) {
            return 0;
        }
    }

    public int ownCount() { return ownLayer.count(); }

    public String ownId(int index) {
        var agents = ownLayer.agents();
        return index >= 0 && index < agents.size() ? agents.get(index).id() : "";
    }

    public double ownX(int index) {
        var agents = ownLayer.agents();
        return index >= 0 && index < agents.size() ? agents.get(index).x() : 0;
    }

    public double ownY(int index) {
        var agents = ownLayer.agents();
        return index >= 0 && index < agents.size() ? agents.get(index).y() : 0;
    }

    public double ownZ(int index) {
        var agents = ownLayer.agents();
        return index >= 0 && index < agents.size() ? agents.get(index).z() : 0;
    }


    public String ownPopulationSnapshot() {
        return personal.knox.npc.own.OwnNpcPopulationCodec.encode(ownPopulation.groups());
    }

    public int ownPopulationRestore(String text) {
        var groups = personal.knox.npc.own.OwnNpcPopulationCodec.decode(text);
        for (var group : groups) {
            if (ownPopulation.group(group.id()) == null) ownPopulation.add(group);
            else ownPopulation.update(group);
        }
        return ownPopulation.groupCount();
    }

    public String ownSnapshot() {
        return personal.knox.npc.own.OwnNpcCodec.encode(ownLayer.snapshotAgents());
    }

    public String ownBootstrap(Object player, int fallbackCount, String agents, String targetZ, String population) {
        return ownBootstrap(player, fallbackCount, agents, targetZ, population, false);
    }

    public String ownBootstrap(Object player, int fallbackCount, String agents, String targetZ, String population,
                               boolean matchPlayerClothes) {
        ownBodies.setMatchPlayerClothes(matchPlayerClothes);
        if (agents != null && !agents.isBlank()) {
            int restored = ownRestore(agents);
            if (targetZ != null && !targetZ.isBlank()) ownTargetZRestore(targetZ);
            if (population != null && !population.isBlank()) ownPopulationRestore(population);
            // Scenario and development saves can contain only materialised A-Life
            // bodies.  They must not suppress the player-selected starting party.
            // Restore the durable state first, then add the missing direct
            // companions exactly once.
            int desired = ownCompanionTraitCount(player);
            if (desired == 0) desired = fallbackCount;
            String started = "";
            if (desired > 0 && !personal.knox.npc.own.OwnNpcRuntimePolicy.hasStartingCompanions(ownLayer.agents())) {
                started = ownStartCompanions(player, desired);
            }
            return "RESTORED:" + restored + (started.isBlank() ? "" : ";STARTED:" + started);
        }
        return "STARTED:" + ownStartCompanions(player, fallbackCount);
    }

    public int ownRestore(String text) {
        ownLayer.restore(personal.knox.npc.own.OwnNpcCodec.decode(text));
        return ownLayer.count();
    }



    private final personal.knox.alife.AlifeRuntime alife = new personal.knox.alife.AlifeRuntime();

    public void alifeSquad(String id, String faction, int members, double health, int supplies,
                           String task, double x, double y, double z, double tx, double ty) {
        alife.submit(id, faction, members, health, supplies, task, x, y, z, tx, ty);
    }

    public String alifeTick(long now, double x, double y, double z, int budget) {
        return alife.tick(now, x, y, z, budget);
    }

    public void alifeOutpost(String id, String faction, double x, double y, double z,
                             int garrison, int supplies, boolean radio) {
        alife.outpost(id, faction, x, y, z, garrison, supplies, radio);
    }

    public int alifeOutposts() { return alife.outpostCount(); }
    public String alifeSilence(String id, int day, int days) { return alife.silence(id, day, days); }
    public int ownAlifeMaterialize(Object player, int max) {
        if (player == null) return 0;
        try {
            double px = ((Number) player.getClass().getMethod("getX").invoke(player)).doubleValue();
            double py = ((Number) player.getClass().getMethod("getY").invoke(player)).doubleValue();
            double pz = ((Number) player.getClass().getMethod("getZ").invoke(player)).doubleValue();
            var near = new java.util.HashSet<String>();
            int count = 0;
            int limit = Math.max(0, Math.min(8, max));
            for (var squad : alife.squads()) {
                if (count >= limit) break;
                if (squad.distanceTo(px, py) > 80) continue;
                for (var member : personal.knox.alife.AlifeMaterializationPlan.members(squad, limit - count)) {
                    near.add(member.id());
                    if (materializeAlifeMember(squad, member, pz)) count++;
                }
            }
            for (var agent : ownLayer.agents())
                if (agent.id().startsWith("alife-") && !near.contains(agent.id())) {
                    ownLayer.remove(agent.id());
                    String strategicId = agent.id().substring("alife-".length()).split("#", 2)[0];
                    alife.dormant(strategicId);
                }
            return count;
        } catch (Throwable error) { return 0; }
    }

    /** Materializes visible members of one named squad without evicting other nearby A-Life bodies. */
    public boolean ownAlifeMaterializeSquad(Object player, String squadId) {
        if (player == null || squadId == null || squadId.isBlank()) {
            System.out.println("[PersonalKnox][alife] materialize skipped player=" + (player != null) + " id=" + squadId);
            return false;
        }
        try {
            double pz = ((Number) player.getClass().getMethod("getZ").invoke(player)).doubleValue();
            int seen = 0;
            for (var squad : alife.squads()) {
                seen++;
                if (squad.id().equals(squadId)) {
                    int materialized = 0;
                    boolean leaderReady = false;
                    for (var member : personal.knox.alife.AlifeMaterializationPlan.members(squad, 64)) {
                        boolean ready = materializeAlifeMember(squad, member, pz);
                        if (ready) materialized++;
                        if (member.leader() && ready) leaderReady = true;
                    }
                    System.out.println("[PersonalKnox][alife] materialize id=" + squadId
                            + " members=" + materialized + " target=" + squad.targetX() + "," + squad.targetY());
                    return leaderReady;
                }
            }
            System.out.println("[PersonalKnox][alife] squad not found id=" + squadId + " squads=" + seen);
        } catch (Throwable error) {
            System.out.println("[PersonalKnox][alife] materialize error " + error);
        }
        return false;
    }

    private boolean materializeAlifeMember(personal.knox.alife.Squad squad,
                                           personal.knox.alife.AlifeMaterializationPlan.Member member, double pz) {
        String id = member.id();
        var plan = personal.knox.alife.AlifeMaterializationPlan.forSquad(squad);
        if (!alife.materializing(squad.id())) return false;
        try {
            if (ownLayer.agent(id) == null) {
                var state = new personal.knox.npc.NpcState(100, 0.3, 0.3, 0.3, 0.7, false, false,
                        personal.knox.npc.NpcState.Role.GUARD, personal.knox.npc.NpcState.Task.GUARD);
                ownLayer.spawn(new personal.knox.npc.own.OwnNpcAgent(id, squad.factionId(),
                        member.x(), member.y(), pz, plan.targetX(), plan.targetY(), squad.supplies(), state));
            }
            // One materialised body carries the strategic route.  The other
            // members are independent nearby people, but follow that leader
            // through the shared Java follow-point service instead of each
            // receiving a competing GUARD path to the same distant square.
            // This keeps pathfinding bounded and avoids a synthetic formation.
            var directive = personal.knox.alife.AlifeMaterializationPlan.directive(squad, member, plan);
            if (directive.order() != personal.knox.npc.own.OwnNpcOrder.FOLLOW) {
                ownLayer.order(id, plan.order(), plan.targetX(), plan.targetY());
            } else {
                if (ownLayer.agent(directive.leaderId()) != null) ownLayer.followLeader(id, directive.leaderId());
                else ownLayer.order(id, plan.order(), plan.targetX(), plan.targetY());
            }
            return alife.active(squad.id());
        } catch (RuntimeException failed) {
            alife.dormant(squad.id());
            return false;
        }
    }

    /** True when a rendered A-Life representative still has its strategic destination. */
    public boolean ownAlifeRouteRetained(String id, double targetX, double targetY) {
        var agent = ownLayer.agent(id);
        return agent != null && id != null && id.startsWith("alife-")
                && Math.abs(agent.targetX() - targetX) < 0.01
                && Math.abs(agent.targetY() - targetY) < 0.01
                && ownLayer.orderOf(id) == personal.knox.npc.own.OwnNpcOrder.GUARD;
    }

    public String alifeRadioCall(String faction, int day, int standing) { return alife.radioCall(faction, day, standing); }
    public String alifeSetting(String key, int value) { return alife.setting(key, value); }
    public String alifeSettings() { return alife.settings(); }
    public String ownAlifeInteraction(int standing) {
        var r = personal.knox.alife.AlifePlayerInteraction.decide(standing, true, true);
        return "greeting=" + r.greeting() + " hostile=" + r.hostile()
                + " trade=" + personal.knox.alife.AlifePlayerInteraction.trade(standing, true)
                + " help=" + personal.knox.alife.AlifePlayerInteraction.help(standing, true)
                + " " + personal.knox.alife.AlifePlayerInteraction.tribute(1, 1, 1);
    }

    public String alifeDirector(int seed, int day) { return alife.director(seed, day); }
    public boolean alifeDirectorReady(int day) { return alife.directorReady(day); }
    public void alifeDirectorDay(int day) { alife.directorDay(day); }
    public String alifeAftermath() { return alife.aftermath(); }
    public int alifeStateCount() { return alife.stateCount(); }
    public int alifeEncounterCount() { return alife.encounterCount(); }
    public String alifeWorldSilence(String id, int day, int days) { return alife.silenceOutpost(id, day, days); }
    public boolean alifeWorldSilent(String id, int day) { return alife.outpostSilent(id, day); }
    public String alifeWorldOperation(int attackers, int defenders, int power, int roll, int day, String faction, String outpost) {
        return alife.operation(attackers, defenders, power, roll, day, faction, outpost);
    }
    public boolean alifeSilent(String id, int day) { return alife.silent(id, day); }
    public String alifeOperation(int attackers, int defenders, int power, int roll, int day, String faction, String outpost) {
        return alife.operation(attackers, defenders, power, power, roll, day, faction, outpost);
    }

    public void alifeEconomy(int food, int water, int meds, int ammo) {
        alife.economy(food, water, meds, ammo);
    }

    public String alifeEvents() { return alife.lastEvents(); }

    public int alifeSquads() { return alife.squadCount(); }
    public int alifePersistActors() { return alife.persistActors(database); }
    public int alifeActorCount() { return alife.actorCount(); }



    public String npcTransferApi(Object npc) { return KnoxTransferProbe.inspect(npc); }

    public int barricadeMissing(int planks, boolean metal) {
        return CompanionBrain.barricadeMissing(planks, metal);
    }
    public int barricadeStockTarget(int missing, boolean nails) {
        return CompanionBrain.barricadeStockTarget(missing, nails);
    }
    public String barricadeStatus(int missing, boolean ownsTask, boolean danger, double idleHours) {
        return CompanionBrain.barricadeStatus(missing, ownsTask, danger, idleHours);
    }

    private PersonalKnoxAPI() {
        var loaded = new ArrayList<Dialogue>();
        try (var stream = PersonalKnoxAPI.class.getResourceAsStream("/personal-knox/dialogues.tsv")) {
            if (stream == null) throw new IllegalStateException("Missing dialogue resource");
            try (var reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    var parts = line.split("\t", 4);
                    if (parts.length != 4) throw new IllegalArgumentException("Invalid dialogue row");
                    loaded.add(new Dialogue(Integer.parseInt(parts[0]), parts[1], parts[2], parts[3]));
                }
            }
        } catch (Exception error) {
            throw new IllegalStateException("Cannot load PersonalKnox dialogues", error);
        }
        if (loaded.isEmpty()) throw new IllegalStateException("Empty dialogues");
        dialogues = List.copyOf(loaded);
    }

    public String condition(double morale, double relationship, double bravery) {
        return CompanionBrain.condition(morale, relationship, bravery);
    }

    public int chooseDialogue(String topic, double morale, double relationship, double bravery, int roll) {
        var condition = condition(morale, relationship, bravery);
        var matching = new ArrayList<Dialogue>();
        var fallback = new ArrayList<Dialogue>();
        for (var row : dialogues) {
            if (!row.topic.equals(topic)) continue;
            if (row.condition.equals(condition)) matching.add(row);
            if (row.condition.equals("default")) fallback.add(row);
        }
        var pool = matching.isEmpty() ? fallback : matching;
        return pool.isEmpty() ? -1 : pool.get(Math.floorMod(roll, pool.size())).id;
    }

    public String dialogueText(int id) {
        return dialogues.stream().filter(row -> row.id == id).map(Dialogue::text).findFirst().orElse("");
    }

    public String targetLevel(double x, double y, double z, double tx, double ty, double tz, double range) {
        return CompanionBrain.targetLevel(x, y, z, tx, ty, tz, range);
    }

    public boolean allowRetreat(boolean inSquad, boolean groupOrder) {
        return CompanionBrain.allowRetreat(inSquad, groupOrder);
    }

    public String baseSchedule(int hour, String current) {
        return CompanionBrain.baseSchedule(hour, current);
    }

    public String supplyPlan(int food, int water, int medicine, boolean weapon, boolean danger, boolean overloaded) {
        return CompanionBrain.supplyPlan(food, water, medicine, weapon, danger, overloaded);
    }

    public boolean supplyCategoryNeeded(String category, int food, int water, int medicine, boolean weapon) {
        return CompanionBrain.supplyCategoryNeeded(category, food, water, medicine, weapon);
    }

    public void resetWorldReactions() { reactions.reset(); }

    public String directionalReaction(String topic, double facingX, double facingY, double dx, double dy) {
        return ThreatDirection.topic(topic, facingX, facingY, dx, dy);
    }

    public boolean isCleanBandage(String itemType, boolean canBandage, boolean infected) {
        return CompanionBrain.cleanBandage(itemType, canBandage, infected);
    }

    public boolean isSupplyFood(double hungerChange, boolean canEat, boolean rotten, boolean burnt,
                                boolean dangerousUncooked, boolean cooked, boolean knownPoison) {
        return SupplyEligibility.food(hungerChange, canEat, rotten, burnt, dangerousUncooked, cooked, knownPoison);
    }

    public boolean isSupplyWater(double amount, boolean pureWater, boolean tainted) {
        return SupplyEligibility.water(amount, pureWater, tainted);
    }

    public String worldReactionTopic(String key, double nowMillis, double health, double playerHealth,
            boolean bleeding, int zombies, boolean rain, boolean dark, boolean corpses) {
        if (!Double.isFinite(nowMillis) || nowMillis < 0 || nowMillis > Long.MAX_VALUE) return "";
        return reactions.observe(key, (long) nowMillis, health, playerHealth, bleeding, zombies, rain, dark, corpses);
    }

    public String worldReactionWithNeeds(String key, double nowMillis, double health, double playerHealth,
            boolean bleeding, int zombies, boolean rain, boolean dark, boolean corpses,
            double hunger, double thirst, double fatigue) {
        if (!Double.isFinite(nowMillis) || nowMillis < 0 || nowMillis > Long.MAX_VALUE) return "";
        return reactions.observe(key, (long) nowMillis, health, playerHealth, bleeding, zombies,
                rain, dark, corpses, hunger, thirst, fatigue);
    }

    /** Java-side bridge for PK-MED-006; Lua only supplies inventory counts and game state. */
    public String mobilityPlan(double mobility, boolean legInjured, boolean bleeding, double pain,
                               boolean canWalk, boolean onSortie, String supplies, boolean hasTool,
                               boolean safe, boolean allowImprovised, int reserveMaterialsPercent) {
        if (supplies == null) throw new IllegalArgumentException("Missing supplies");
        var stock = new java.util.LinkedHashMap<String, Integer>();
        for (var part : supplies.split(";")) {
            if (part.isBlank()) continue;
            int split = part.indexOf('=');
            if (split <= 0 || split == part.length() - 1)
                throw new IllegalArgumentException("Invalid supply entry");
            String id = part.substring(0, split).trim();
            int count;
            try { count = Integer.parseInt(part.substring(split + 1).trim()); }
            catch (NumberFormatException error) { throw new IllegalArgumentException("Invalid supply count", error); }
            stock.merge(id, count, Integer::sum);
        }
        var patient = new personal.knox.medical.PatientMobilityAssessment(
                mobility, legInjured, bleeding, pain, canWalk, onSortie);
        var plan = personal.knox.medical.MedicalSupplyPlanner.plan(patient, stock, hasTool,
                new personal.knox.medical.MedicalSupplyPlanner.Policy(safe, allowImprovised,
                        reserveMaterialsPercent));
        var text = new StringBuilder("action=").append(plan.action().name())
                .append(" aid=").append(plan.aidId() == null ? "" : plan.aidId())
                .append(" projected=").append(plan.projectedMobility())
                .append(" reason=").append(plan.reason());
        if (!plan.cost().isEmpty()) {
            text.append(" cost=");
            boolean first = true;
            for (var entry : plan.cost().entrySet()) {
                if (!first) text.append(',');
                text.append(entry.getKey()).append('=').append(entry.getValue());
                first = false;
            }
        }
        return text.toString();
    }

    public String careAction(double nowMillis, double health, int bleedingParts, double pain,
            double thirst, double hunger, boolean busy, boolean danger,
            boolean medic, boolean drink, boolean eat, boolean armed) {
        if (!Double.isFinite(nowMillis) || nowMillis < 0 || nowMillis > Long.MAX_VALUE) return PlayerCare.NONE;
        return care.decide((long) nowMillis, health, bleedingParts, pain, thirst, hunger,
                busy, danger, medic, drink, eat, armed);
    }

    public void careDone(String action, double nowMillis) {
        if (Double.isFinite(nowMillis) && nowMillis >= 0 && nowMillis <= Long.MAX_VALUE)
            care.done(action, (long) nowMillis);
    }

    public void careUnavailable(String action, double nowMillis) {
        if (Double.isFinite(nowMillis) && nowMillis >= 0 && nowMillis <= Long.MAX_VALUE)
            care.unavailable(action, (long) nowMillis);
    }

    public void resetCare() { care.reset(); }

    public double itemObjection(int kind, double hunger, double thirst, double health,
                                int freeSlots, int ammo) {
        ItemNeedPolicy.Kind type = switch (kind) {
            case 0 -> ItemNeedPolicy.Kind.FOOD;
            case 1 -> ItemNeedPolicy.Kind.WATER;
            case 2 -> ItemNeedPolicy.Kind.MEDICAL;
            case 3 -> ItemNeedPolicy.Kind.AMMO;
            default -> ItemNeedPolicy.Kind.OTHER;
        };
        return ItemNeedPolicy.weight(type,
                new ItemNeedPolicy.State(hunger, thirst, health, freeSlots, ammo));
    }

    public String groupChoice(double attackWeight, double holdWeight, double retreatWeight, int leaderChoice) {
        if (!Double.isFinite(attackWeight + holdWeight + retreatWeight)
                || attackWeight < 0 || holdWeight < 0 || retreatWeight < 0) return "hold";
        var votes = List.of(
                new GroupDecision.Vote(GroupDecision.Choice.ATTACK, Math.max(0.01, attackWeight)),
                new GroupDecision.Vote(GroupDecision.Choice.HOLD, Math.max(0.01, holdWeight)),
                new GroupDecision.Vote(GroupDecision.Choice.RETREAT, Math.max(0.01, retreatWeight)));
        GroupDecision.Choice leader = switch (leaderChoice) {
            case 1 -> GroupDecision.Choice.ATTACK;
            case 2 -> GroupDecision.Choice.HOLD;
            case 3 -> GroupDecision.Choice.RETREAT;
            default -> null;
        };
        return GroupDecision.decide(votes, leader).name().toLowerCase(java.util.Locale.ROOT);
    }

    public double npcNeedRate(int choice) {
        return NpcNeeds.rate(choice);
    }

    public boolean helpAllowed(int frequency, double nowMillis, double lastAtMillis) {
        if (!Double.isFinite(nowMillis) || !Double.isFinite(lastAtMillis)
                || nowMillis < 0 || lastAtMillis < 0
                || nowMillis > Long.MAX_VALUE || lastAtMillis > Long.MAX_VALUE) return false;
        return HelpPolicy.allowed(frequency, (long) nowMillis, (long) lastAtMillis);
    }

    public double helpInterval(int frequency) {
        return HelpPolicy.interval(frequency);
    }

    public boolean upkeepNeedsRepair(int condition, int max) {
        return UpkeepPolicy.needsRepair(condition, max);
    }

    public int upkeepAmmo(int current, int magazine) {
        return UpkeepPolicy.ammoToAdd(current, magazine);
    }

    public boolean upkeepNeedsMagazine(int count) {
        return UpkeepPolicy.needsMagazine(count);
    }
}
