"""Exercise the actual Lua-to-Java follow call on an upper floor."""
from pathlib import Path
from lupa.lua51 import LuaRuntime
lua=LuaRuntime(unpack_returned_tuples=True)
lua.execute('''
callbacks={};errors={};followCalls=0
package.preload['PersonalKnox/Settings']=function()return {
 diagnosticsEnabled=function()return false end, performanceMode=function()return false end,
 activeBodyLimit=function()return 64 end, bodyMoveBudget=function()return 8 end,
 bodySyncBudgetMs=function()return 8 end, bodySpawnBudget=function()return 4 end,
 zombieAttackOwnNpc=function()return false end, chatterFrequency=function()return 45 end,
 companionCount=function()return 2 end, matchPlayerClothes=function()return false end,
 alifeSetting=function()end, baseRule=function()end, interval=function()return 60 end}end
package.preload['PersonalKnox/Perf']=function()return {skip=function()return false end}end
package.preload['PersonalKnox/Util']=function()return {}end
function print(text)if text:find('error:',1,true)then table.insert(errors,text)end end
function isClient()return false end
function getTimestampMs()return 10000 end
function getAverageFPS()return 60 end
local player={isDead=function()return false end,getX=function()return 10.5 end,getY=function()return 20.5 end,getZ=function()return 2 end,getModData=function()return {}end}
function getSpecificPlayer()return player end
local function noop()return 0 end
local api={knoxGroupMembers=function()return 0 end,ownGroup=function()end,ownSync=function()end,
 ownTick=function()end,ownActive=function()return 0 end,ownBodiesSync=function()return 0 end,
 knoxMemberSnapshot=function()return ''end,knoxStatus=function()return 'ok'end,
 ownSetSyncBudget=function(_,ms)assert(ms==8)end,
 ownSetAlertChatterFrequency=function(_,seconds)assert(seconds==45,'chatter frequency must reach the API')end,
 ownAlifeMaterialize=function()return 0 end,
 ownBaseRule=function()end,ownBaseDaily=function()return 0 end,ownBaseCook=function()return 0 end,
 ownBaseProduce=function()return 0 end,ownFarmTick=function()return 0 end,
 ownFacilityCount=function()return 0 end,ownFacilityTick=function()return 0 end,
 ownBlueprintTick=function()return 0 end,ownBaseCraftAmmo=function()return 0 end,
 ownBaseFish=function()return 0 end,ownBaseHunt=function()return 0 end,
 ownBaseLaundry=function()return 0 end,ownCleanCorpses=function()return 0 end,
 ownHasProfession=function()return false end,ownRestoreBase=function()end,
 ownRestoreEquipment=function()end,ownRestoreIdentities=function()end,
 ownLoadIdentities=function()end,ownPersistIdentities=function()end,
 ownBaseSnapshot=function()return ''end,ownEquipmentSnapshot=function()return ''end,
 ownIdentitySnapshot=function()return ''end,ownSnapshot=function()return ''end,
 ownPopulationSnapshot=function()return ''end,ownTargetZSnapshot=function()return ''end,
 dbPutData=function()end,dbBackupNow=function()end,
 ownRuntimeTick=function(_,player,members,limit,budget,radius)
  local x,y,z=player:getX(),player:getY(),player:getZ()
  assert(members==0 and limit==64 and budget==8 and radius==80)
  assert(type(z)=='number','Java primitive double must not receive nil')
  assert(x==10.5 and y==20.5 and z==2,'Forward the actual player floor')
  followCalls=followCalls+1
 end}
PersonalKnoxAPI={getInstance=function()return api end}
Events={OnSave={Add=function()end},OnGameStart={Add=function()end},OnPlayerUpdate={Add=function(fn)table.insert(callbacks,fn)end}}
''')
source=Path(__file__).resolve().parents[1]/'common/media/lua/client/PersonalKnox/OwnNpc.lua'
module=lua.execute(source.read_text());module.install(lua.table_from({'roster':lambda _:lua.table()}))
lua.execute("for _,callback in ipairs(callbacks)do callback()end;assert(followCalls==1,'Follow call failed: '..table.concat(errors,'; '));assert(#errors==0)")
print('Own-NPC bridge passed: actual upper-floor player and budgets reach the Java runtime without nil/error.')
