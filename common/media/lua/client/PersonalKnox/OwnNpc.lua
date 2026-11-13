-- Thin game-event bridge; own NPC state and bodies live in the Java core.
local OwnNpc = {}
local Settings = require "PersonalKnox/Settings"
local Perf = require "PersonalKnox/Perf"
local Util = require "PersonalKnox/Util"

local deps
local INTERVAL_MS, LOG_MS = 2000, 60000
local last, lastLog, logged, lastSave, lastFollowPulse = 0, 0, false, 0, 0
local pendingEquipment = nil
local lastCorpseClean = 0
local lastBaseProduce = 0
local lastBaseDaily = 0
local lastRules = 0
local lastAlife = 0
local lastAlifeSettings = 0
local pendingBase = nil

local function saveState()
    if isClient() or not PersonalKnoxAPI then return end
    local player=getSpecificPlayer(0)
    if not player then return end
    local api=PersonalKnoxAPI.getInstance()
    local data=player:getModData()
    local agents,population,targetZ=api:ownSnapshot(),api:ownPopulationSnapshot(),api:ownTargetZSnapshot()
    data.PersonalKnoxOwnNpc=agents
    data.PersonalKnoxOwnPopulation=population
    data.PersonalKnoxTargetZ=targetZ
    data.PersonalKnoxEquipment=api:ownEquipmentSnapshot()
    data.PersonalKnoxIdentities=api:ownIdentitySnapshot()
    pcall(function()
        api:dbPutData("own", "agents", data.PersonalKnoxOwnNpc or "")
        api:dbPutData("own", "population", data.PersonalKnoxOwnPopulation or "")
        api:dbPutData("own", "equipment", data.PersonalKnoxEquipment or "")
        api:dbPutData("own", "identities", data.PersonalKnoxIdentities or "")
        api:dbPutData("own", "base", data.PersonalKnoxBase or "")
    end)
    pcall(function() api:ownPersistIdentities() end)
    pcall(function() api:dbBackupNow() end)
    pcall(function()
        if PersonalWorldGenAPI then PersonalWorldGenAPI.getInstance():worldDbBackupNow() end
    end)
    data.PersonalKnoxBase=api:ownBaseSnapshot()
end

local function tick()
    if isClient() or not PersonalKnoxAPI then return end
    local player = getSpecificPlayer(0)
    if not player or player:isDead() then return end
    local now = getTimestampMs()
    local api = PersonalKnoxAPI.getInstance()
    -- This is intentionally separate from the 2s strategic tick.  It only
    -- drives at most four starting bodies along existing paths, so companions
    -- react while the player is walking without waking A-Life every frame.
    -- A short, bounded visual pulse avoids the 0.25-second positional jumps
    -- that made companions look like sliding chess pieces.  Path requests are
    -- independently throttled in Java, so this only advances existing paths.
    local pulseInterval = 50
    local okFps, currentFps = pcall(function() return getAverageFPS() end)
    if okFps and type(currentFps) == "number" and currentFps > 0 and currentFps < 30 then pulseInterval = 100 end
    if now - lastFollowPulse >= pulseInterval then
        lastFollowPulse = now
        pcall(function() api:ownLocomotionPulse(player) end)
    end
    local interval = INTERVAL_MS
    local okFps, fps = pcall(function() return getAverageFPS() end)
    if okFps and type(fps) == "number" and fps > 0 and fps < 30 then interval = 5000 end
    if now - last < interval then return end
    last = now
    if Settings.performanceMode() then return end
    local members = api:knoxGroupMembers(player)
    if members == 0 then
        for _, npc in ipairs(deps.roster(player)) do
            if npc:getWorldObject() and not npc:getWorldObject():isDead() then members = members + 1 end
        end
    end
    local ownActive = api:ownActive()
    if ownActive > members then members = ownActive end
    local px, py, pz = player:getX(), player:getY(), player:getZ()
    api:ownSetSyncBudget(Settings.bodySyncBudgetMs())
    api:ownSetFollowSpacing(Settings.followDistance())
    api:ownSetAlertChatterFrequency(Settings.chatterFrequency())
    local runtime = api:ownRuntimeTick(player, members, Settings.activeBodyLimit(),
        Settings.bodyMoveBudget(), 80, Settings.zombieAttackOwnNpc(), Settings.bodySpawnBudget())
    if now - lastAlifeSettings >= 10000 then
        lastAlifeSettings = now
        for _, key in ipairs({"factionCount","patrolCount","eventFrequency","raidFrequency","ambushChance","checkpointChance","sniperChance","punitiveChance","baseRaidChance","nearRadius","farRadius","budgetMs","maxSquads","memoryDays","warningChance","leaveChance","regroupMorale","woundedPercent","radioRange","diagnostics"}) do
            local value = Settings.alifeSetting(key)
            if value then api:alifeSetting(key, value) end
        end
    end
    -- Starting companions are direct, player-owned bodies.  Do not materialise
    -- unrelated A-Life squads beside them: it obscures the party and wastes the
    -- active-body budget.  A-Life remains active on the global map.
    local hasStartingCompanions = tostring(api:ownSnapshot()):find("debug#", 1, true) ~= nil
    if not hasStartingCompanions and now - lastAlife >= 10000 then
        lastAlife = now
        local ok, count = pcall(function() return api:ownAlifeMaterialize(player, 4) end)
        if ok and count and count > 0 then print("[PersonalKnox][alife-bodies] " .. tostring(count)) end
    end
    if now - lastRules >= 5000 then
        lastRules = now
        for _, key in ipairs({"foodCap","waterCap","medsCap","materialsCap","fuelCap","ammoCap","farmYield","cookMeals","waterYield","fishYield","huntYield","scavengeFood","scavengeMeds","moraleGain","moraleLoss","healAmount","buildRate","generatorHoursPerFuel","vehicleKmPerFuel","dailyWater"}) do
            local value = Settings.baseRule(key)
            if value then api:ownBaseRule(key, value) end
        end
    end
    if now - lastBaseDaily >= Settings.interval("baseDailyMinutes", 5) * 60000 then
        lastBaseDaily = now
        print("[PersonalKnox][base] daily " .. tostring(api:ownBaseDaily(api:ownActive())))
    end
    if now - lastBaseProduce >= Settings.interval("baseProduceMinutes", 1) * 60000 then
        lastBaseProduce = now
        if api:ownHasProfession("COOK") then
            print("[PersonalKnox][base] cook " .. tostring(api:ownBaseCook()))
        end
        for _, profession in ipairs({"WATER", "FARMER"}) do
            if api:ownHasProfession(profession) then
                local stock = api:ownBaseProduce(profession)
                print("[PersonalKnox][base] " .. profession .. " " .. tostring(stock))
            end
        end
        if api:ownHasProfession("FARMER") then
            print("[PersonalKnox][base] farm " .. tostring(api:ownFarmTick(true)))
        end
        if api:ownFacilityCount() > 0 then
            print("[PersonalKnox][base] facility " .. tostring(api:ownFacilityTick()))
        end
        if api:ownHasProfession("BUILD") then
            print("[PersonalKnox][base] build " .. tostring(api:ownBlueprintTick(1)))
        end
        if api:ownHasProfession("CRAFT") then
            print("[PersonalKnox][base] ammo " .. tostring(api:ownBaseCraftAmmo()))
        end
        if api:ownHasProfession("FISH") then
            print("[PersonalKnox][base] fish " .. tostring(api:ownBaseFish()))
        end
        if api:ownHasProfession("HUNT") then
            print("[PersonalKnox][base] hunt " .. tostring(api:ownBaseHunt()))
        end
        if api:ownHasProfession("LAUNDRY") then
            print("[PersonalKnox][base] laundry " .. tostring(api:ownBaseLaundry()))
        end
    end
    if now - lastCorpseClean >= Settings.interval("baseCorpseSeconds", 30) * 1000 then
        lastCorpseClean = now
        if api:ownHasProfession("CORPSE") then
            local cleaned = api:ownCleanCorpses(15)
            if cleaned and cleaned > 0 then print("[PersonalKnox][base] corpses=" .. tostring(cleaned)) end
        end
    end
    if pendingBase and api:ownActive() > 0 then
        pcall(function() api:ownRestoreBase(pendingBase) end)
        pendingBase = nil
    end
    if pendingEquipment and api:ownActive() > 0 then
        pcall(function() api:ownRestoreEquipment(pendingEquipment) end)
        pendingEquipment = nil
    end
    if now - lastSave >= 60000 then
        lastSave = now
        saveState()
    end
    if not logged then
        logged = true
        print("[PersonalKnox][knox-roster] " .. tostring(api:knoxMemberSnapshot(player)))
        print("[PersonalKnox][own-npc] members=" .. tostring(members) .. " " .. tostring(runtime) .. " " .. tostring(api:knoxStatus()))
    elseif Settings.diagnosticsEnabled() and now - lastLog >= LOG_MS then
        lastLog = now
        print("[PersonalKnox][own-npc] members=" .. tostring(members) .. " " .. tostring(runtime) .. " " .. tostring(api:knoxStatus()))
    end
end

local function ensurePlayerClothes(player)
    if not player then return end
    local worn = player:getWornItems()
    if worn and worn:size() >= 3 then return end
    local inventory = player:getInventory()
    local slots = ItemBodyLocation
    local items = {
        {"Base.Tshirt_WhiteLongSleeve", slots.TSHIRT},
        {"Base.Trousers", slots.PANTS},
        {"Base.Shoes_Black", slots.SHOES},
    }
    for _, entry in ipairs(items) do
        local item = inventory:AddItem(entry[1])
        if item then player:setWornItem(entry[2], item) end
    end
    print("[PersonalKnox] player clothes restored")
end

function OwnNpc.install(adapters)
    deps = adapters
    Events.OnGameStart.Add(function()
        local player = getSpecificPlayer(0)
        if not player or not PersonalKnoxAPI then return end
        local data = player:getModData() or {}
        local api0 = PersonalKnoxAPI.getInstance()
        local function dbOr(key, fallback)
            local value = api0:dbData("own", key, "")
            return value ~= "" and value or fallback
        end
        pendingEquipment = dbOr("equipment", data.PersonalKnoxEquipment)
        pcall(function()
            local api = PersonalKnoxAPI.getInstance()
            api:ownRestoreIdentities(dbOr("identities", data.PersonalKnoxIdentities or ""))
            api:ownLoadIdentities()
        end)
        pendingBase = dbOr("base", data.PersonalKnoxBase)
        local ok, result = pcall(function()
            return PersonalKnoxAPI.getInstance():ownBootstrap(
                player, Settings.companionCount(),
                dbOr("agents", data.PersonalKnoxOwnNpc or ""),
                data.PersonalKnoxTargetZ or "",
                dbOr("population", data.PersonalKnoxOwnPopulation or ""),
                Settings.matchPlayerClothes())
        end)
        if ok then
            local api = PersonalKnoxAPI.getInstance()
            for _, key in ipairs({"foodCap","waterCap","medsCap","materialsCap","fuelCap","ammoCap","farmYield","cookMeals","waterYield","fishYield","huntYield","scavengeFood","scavengeMeds","moraleGain","moraleLoss","healAmount","buildRate","generatorHoursPerFuel","vehicleKmPerFuel","dailyWater"}) do
                local value = Settings.baseRule(key)
                if value then api:ownBaseRule(key, value) end
            end
            print("[PersonalKnox][own-npc] bootstrap " .. tostring(result))
        else
            print("[PersonalKnox] Own-NPC bootstrap error: " .. tostring(result))
        end
        pcall(ensurePlayerClothes, player)
    end)
    Events.OnSave.Add(function()
        local ok,err=pcall(saveState)
        if not ok then print("[PersonalKnox] Own-NPC save error: "..tostring(err)) end
    end)
    -- Unlike Knox's dedicated IsoNpcPlayer, our safe B42 body adapter has no
    -- custom engine update override.  OnPlayerUpdate is not emitted reliably
    -- for every single-player simulation state (notably after closing an
    -- interior), which left a visible companion frozen after the first pulse.
    -- OnTick is the stable client game loop; tick() still rate-limits the body
    -- motion to 250 ms and the strategic simulation to two seconds.
    Events.OnTick.Add(function()
        local ok, err = pcall(tick)
        if not ok then print("[PersonalKnox] Own-NPC poll error: " .. tostring(err)) end
    end)
end

return OwnNpc
