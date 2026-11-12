-- Optional UI integration; no target search and no Java patch.
local Interaction = {}
local deps

-- Own bodies are IsoPlayer subclasses the adapter knows directly;
-- Knox NPC wrappers expose their body through getWorldObject().
-- Resolve entirely on the Java side: Lua must never call body methods that
-- ByteBuddy subclasses may not have (a Kahlua "Tried to call nil" escapes pcall).
local function ownBodyObject(npc)
    if not PersonalKnoxAPI or not npc then return nil end
    local ok, body = pcall(function() return PersonalKnoxAPI.getInstance():ownNpcBody(npc) end)
    return ok and body or nil
end

local function nearTarget(player, npc)
    if isClient() or not classFilesInstalled or not player or player:isDead() or not npc then return false end
    local body = ownBodyObject(npc)
    if not body then return false end
    local okDead, dead = pcall(function() return body:isDead() end)
    if okDead and dead then return false end
    if math.abs(body:getZ() - player:getZ()) > 0.5 then return false end
    local dx, dy = body:getX() - player:getX(), body:getY() - player:getY()
    return dx * dx + dy * dy <= 100 and player:CanSee(body)
end

local function ownBodyId(npc)
    local body = ownBodyObject(npc)
    if not body then return "" end
    local okId, id = pcall(function() return PersonalKnoxAPI.getInstance():ownBodyId(body) end)
    return okId and id or ""
end

local function eligible(player, npc)
    if not PersonalKnoxAPI or not nearTarget(player, npc) then return false end
    local ok, member = pcall(deps.isMember, player, npc)
    return (ok and member) or ownBodyId(npc) ~= ""
end

-- Harvest runs every frame while aiming, and nativeActions/addonOptions/Java
-- membership lookups per frame caused a visible aiming delay. Cache the
-- harvested rows per target for a short TTL and reuse them between rebuilds.
local HARVEST_TTL_MS = 300
local HARVEST_CACHE_MAX = 32
local harvestCache = {}
local harvestCacheCount = 0

local function cacheKey(player, npc)
    return tostring(player and player:getPlayerNum()) .. ":" .. tostring(npc)
end

local function harvestCached(player, npc)
    if not getTimestampMs then return false, nil end
    local key = cacheKey(player, npc)
    local entry = harvestCache[key]
    if entry and getTimestampMs() - entry.at <= HARVEST_TTL_MS then
        return true, entry
    end
    return false, entry
end

local function popup(player)
    local num = player:getPlayerNum()
    local menu = ISContextMenu.get(num,
        getPlayerScreenLeft(num) + getPlayerScreenWidth(num) / 2,
        getPlayerScreenTop(num) + getPlayerScreenHeight(num) / 2)
    ISContextMenu.globalPlayerContext = num
    return menu
end

local function openOwn(menu, player, id)
    local api = PersonalKnoxAPI.getInstance()
    menu:addOption(getText("ContextMenu_PersonalKnox_CheckStatus"), player, function(p)
        p:Say(tostring(api:ownSummary(id)))
    end)
    menu:addOption(getText("ContextMenu_PersonalKnox_Squad"), player, function()
        local panel = require "PersonalKnox/OwnNpcPanel"
        panel.toggle(player)
    end)
    menu:addOption(getText("ContextMenu_PersonalKnox_Base"), player, function()
        local panel = require "PersonalKnox/OwnNpcBasePanel"
        panel.toggle(player)
    end)
    menu:addOption(getText("ContextMenu_PersonalKnox_Follow"), player, function(p)
        api:ownOrderMode(id, "FOLLOW", p:getX(), p:getY())
    end)
    menu:addOption(getText("ContextMenu_PersonalKnox_Hold"), player, function(p)
        api:ownOrderMode(id, "HOLD", p:getX(), p:getY())
    end)
end

function Interaction.open(player, npc)
    -- Recheck on selection: the target can leave or die while a menu is open.
    if not eligible(player, npc) then return end
    local menu = popup(player)
    local id = ownBodyId(npc)
    if id ~= "" then
        openOwn(menu, player, id)
    else
        deps.reactions(menu, player)
        deps.fill(menu, player, npc)
    end
end

local function nativeActions(player, npc)
    local data = getPlayerData and getPlayerData(player:getPlayerNum())
    local panel = data and data.npcContextualActionListUI
    if not panel or not NpcContextualActionListUI or not NpcContextualActionListUI.buildNpcActions then return nil end
    return NpcContextualActionListUI.buildNpcActions(panel, npc)
end

local function selectNative(player, npc, label)
    -- Permission was captured when the list was built; re-checking CanSee here
    -- is what swallowed a valid click when another body overlapped the target.
    for _, action in ipairs(nativeActions(player, npc) or {}) do
        if action.label == label and action.onSelect and not action.navigation then
            action.onSelect()
            return
        end
    end
end

local function addonOptions(player, npc)
    local options = {}
    local collector = {}
    function collector:addOption(label, target, fn, ...)
        if not fn then return end
        options[#options + 1] = {label=label, target=target, fn=fn, args={...}, n=select("#", ...)}
    end
    deps.reactions(collector, player)
    local ok, err = pcall(deps.fill, collector, player, npc)
    if not ok then
        print('[PersonalKnox][own-menu] fill error: ' .. tostring(err))
    end
    return options
end

local function selectAddon(player, npc, label)
    -- Authorization is decided by the harvest that built this row; a click must
    -- not re-run it (transient detection blips killed valid Check Status).
    for _, option in ipairs(addonOptions(player, npc)) do
        if option.label == label then
            option.fn(option.target, unpack(option.args, 1, option.n))
            return
        end
    end
end

function Interaction.attach()
    if NpcContextualActionListUI and not Interaction.knoxAttached then
        local original = NpcContextualActionListUI.buildNpcActions
        if type(original) == "function" then
            NpcContextualActionListUI.buildNpcActions = function(panel, npc)
                local actions = original(panel, npc)
                local player = getSpecificPlayer(panel.playerNum)
                if eligible(player, npc) then
                    table.insert(actions, 1, {
                        label = getText("ContextMenu_PersonalKnox_Squad"), npc = npc,
                        onSelect = function() Interaction.open(player, npc) end,
                    })
                end
                return actions
            end
            Interaction.knoxAttached = true
        end
    end
    if ViewpointInteract and type(ViewpointInteract.harvest) == "function" and not Interaction.viewpointAttached then
        local original = ViewpointInteract.harvest
        ViewpointInteract.harvest = function(player, object)
            local result = original(player, object)
            if not result or not result.labels or not result.enabled then return result end
            -- Knox NPCs wrap a body in IsoNpcPlayer; our own bodies are IsoPlayer subclasses.
            local npc = object
            if instanceof(object, "IsoNpcPlayer") then npc = object:getMetaCharacter() end
            if not npc then return result end
            local function add(group, label, callback)
                local name = getText("ContextMenu_PersonalKnox_ActionLabel", group, label)
                table.insert(ViewpointInteract.actions, {
                    name = name, fn = callback, args = {player, npc, label}, n = 3, enabled = true,
                })
                table.insert(result.labels, name)
                table.insert(result.enabled, true)
            end
            local near = nearTarget(player, npc)
            local squadLabel = getText("ContextMenu_PersonalKnox_Squad")
            local cached, entry = harvestCached(player, npc)
            if cached and entry.near == near and #entry.rows > 0 then
                for _, row in ipairs(entry.rows) do
                    add(row.group, row.label, row.select)
                end
                return result
            end
            local rows = {}
            local function buildRow(group, label, select)
                rows[#rows + 1] = {group=group, label=label, select=select}
                add(group, label, select)
            end
            if near then
                for _, action in ipairs(nativeActions(player, npc) or {}) do
                    if action.onSelect and not action.navigation and action.label ~= squadLabel then
                        buildRow("Knox", action.label, selectNative)
                    end
                end
                if eligible(player, npc) then
                    for _, option in ipairs(addonOptions(player, npc)) do
                        buildRow(squadLabel, option.label, selectAddon)
                    end
                end
            end
            local key = cacheKey(player, npc)
            if not harvestCache[key] then harvestCacheCount = harvestCacheCount + 1 end
            harvestCache[key] = {at=getTimestampMs and getTimestampMs() or 0, near=near, rows=rows}
            if harvestCacheCount > HARVEST_CACHE_MAX then
                -- Cheap bounded sweep: drop expired entries.
                local now = getTimestampMs and getTimestampMs() or 0
                local kept = 0
                local survivors = {}
                for k, entry in pairs(harvestCache) do
                    if now - entry.at <= HARVEST_TTL_MS then
                        survivors[k] = entry
                        kept = kept + 1
                    end
                end
                harvestCache = survivors
                harvestCacheCount = kept
            end
            return result
        end
        Interaction.viewpointAttached = true
    end
end

function Interaction.install(adapters)
    deps = adapters
    Events.OnGameStart.Add(Interaction.attach)
end
return Interaction
