#!/usr/bin/env bash
# Dev-only launcher for the two standalone map/companion mods.
# It does not modify the normal ~/Zomboid profile and does not replace launch_dev.sh.
set -euo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
DEV_ROOT="${DEV_ROOT:-$(cd -- "$SCRIPT_DIR/.." && pwd)}"
PZ_USERDATA="${PZ_USERDATA:-/home/j0schi/SteamLibrary/steamapps/common/ProjectZomboid/work/pz-userdata}"
PZ_CACHE="${PZ_CACHE:-/home/j0schi/SteamLibrary/steamapps/common/ProjectZomboid/work/pz-cache}"
export DISPLAY="${DISPLAY:-:1}"

exec python3 "$DEV_ROOT/tools/dev_launch.py" \
  --profile minimal \
  --userdata "$PZ_USERDATA" \
  --source "$DEV_ROOT" \
  --cache-dir "$PZ_CACHE" \
  --add-mod PZNeedsPlus \
  --add-mod PZHordeDirector \
  --build \
  --trust-local-builds \
  --restart \
  --detach \
  --no-debug \
  --nosteam \
  "$@"
