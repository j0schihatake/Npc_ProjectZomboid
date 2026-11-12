# PersonalKnox dev runbook

Рабочий каталог:

```text
/home/j0schi/SteamLibrary/steamapps/common/ProjectZomboid/work/PersonalKnox-dev
```

## Канонический запуск (чистый save без KEE)

```bash
./tools/launch_dev.sh --profile both \
  --source /home/j0schi/SteamLibrary/steamapps/common/ProjectZomboid/work/PersonalKnox-dev \
  --worldgen-source /home/j0schi/SteamLibrary/steamapps/common/ProjectZomboid/work/PersonalWorldGen-dev \
  --cache-dir /home/j0schi/SteamLibrary/steamapps/common/ProjectZomboid/work/pz-cache \
  --userdata /home/j0schi/SteamLibrary/steamapps/common/ProjectZomboid/work/pz-userdata \
  --scenario-save /home/j0schi/SteamLibrary/steamapps/common/ProjectZomboid/work/pz-userdata/Saves/Sandbox/2026-11-11_03-59-26-clean \
  --build --trust-local-builds --restart --detach --no-debug --nosteam \
  --scenario-seconds 30
```

`--userdata` изолирован от `~/Zomboid`; `~/Zomboid` — normal Steam userdata, только чтение.

## Старый save с KEE

Добавить к той же команде:

```text
--scenario-save /home/j0schi/SteamLibrary/steamapps/common/ProjectZomboid/work/pz-userdata/Saves/Sandbox/2026-11-13_00-45-18-copy
--add-mod KnoxEventExpandedNpc
--add-mod KnoxEventExpandedNpcRU
```

Без KEE старый save падает на `kee:companions_2` (`PlayerDB.loadPlayer NPE`).

## Проверка

```text
work/pz-cache/console.txt
work/pz-cache/Lua/PersonalKnox-dev-scenario-result.json
```

Ожидаемо: `summary passed=123 failed=1`; известный FAIL — `alife-bodies`.

## Запрещено

- менять `tools/launch_dev.sh`, `tools/dev_launch.py`, `tools/launch_game.sh`, `tools/launch_test.sh`;
- запускать normal и dev одновременно;
- писать в `~/Zomboid` или использовать его как userdata.
