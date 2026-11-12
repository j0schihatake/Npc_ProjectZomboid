-- Compatibility shim. Target selection runs in the bounded Java runtime tick.
local ZombieAggro = {}
local Settings = require "PersonalKnox/Settings"

function ZombieAggro.install()
    -- Kept so external scripts requiring this module do not fail.
end

return ZombieAggro
