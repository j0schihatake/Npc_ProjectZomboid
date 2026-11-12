# PersonalKnox — правила запуска

Полный runbook: [RUNBOOK.md](RUNBOOK.md).

Работай только в:

```text
/home/j0schi/SteamLibrary/steamapps/common/ProjectZomboid/work/PersonalKnox-dev
```

Запуск игры — только существующим защищённым скриптом, из этого workdir, без правок
launch-скриптов. Каноническая команда находится в `RUNBOOK.md`; используй чистый save
`work/pz-userdata/Saves/Sandbox/2026-11-11_03-59-26-clean` и изолированный
`--userdata work/pz-userdata`.

`~/Zomboid` — normal Steam userdata, только чтение; не запускай normal и dev одновременно.
