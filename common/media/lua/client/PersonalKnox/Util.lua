local Util = {}

-- Prefer our Java-side key (safe against missing methods on ByteBuddy bodies),
-- then getId for plain tables in tests, then getUsername.
function Util.id(npc)
    if not npc then return "none" end
    if PersonalKnoxAPI then
        local ok, key = pcall(function() return PersonalKnoxAPI.getInstance():ownNpcKey(npc) end)
        if ok and key ~= nil and key ~= "" then return tostring(key) end
    end
    local ok, id = pcall(function() return npc.getId and npc:getId() end)
    if ok and id ~= nil and id ~= "" then return tostring(id) end
    local ok2, name = pcall(function() return npc.getUsername and npc:getUsername() end)
    if ok2 and name ~= nil and name ~= "" then return tostring(name) end
    return "npc"
end

-- B42 removed getItemCountFromTypeRecursive on some builds; fall back to a bounded scan.
function Util.countAmmo(inventory, itemKey)
    if not inventory or not itemKey then return 0 end
    local method = inventory.getItemCountFromTypeRecursive
    if type(method) == "function" then
        local ok, count = pcall(method, inventory, itemKey)
        if ok and type(count) == "number" then return count end
    end
    local total, items = 0, inventory:getItems()
    for i = 0, items:size() - 1 do
        local item = items:get(i)
        local full = item:getFullType()
        if full == itemKey or item:getType() == itemKey then total = total + item:getCount() end
    end
    return total
end

return Util
