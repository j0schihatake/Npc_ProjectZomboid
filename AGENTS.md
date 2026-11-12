# PersonalKnox — правила запуска

Полный runbook: [RUNBOOK.md](RUNBOOK.md).

Работай только в:

```text
/home/j0schi/SteamLibrary/steamapps/common/ProjectZomboid/work/PersonalKnox-dev
```

Запуск игры — только существующим защищённым скриптом, из этого workdir, без правок
launch-скриптов.

## Каноническая команда (чистый save без KEE)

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

Для старого save с KEE добавить:

```text
--scenario-save /home/j0schi/SteamLibrary/steamapps/common/ProjectZomboid/work/pz-userdata/Saves/Sandbox/2026-11-13_00-45-18-copy
--add-mod KnoxEventExpandedNpc
--add-mod KnoxEventExpandedNpcRU
```

`~/Zomboid` — normal Steam userdata, только чтение; не запускай normal и dev одновременно.
