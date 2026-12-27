#!/usr/bin/env bash
# 停止选定服务，清理进程组及端口；停止后端时保留持久化数据卷。
set -euo pipefail
ROOT_DIR="$(cd "$(dirname "$0")" && pwd)"
services=()
for argument in "$@"; do
  case "$argument" in
    --frontend) services+=(frontend) ;;
    --backend|--bookstore) services+=(backend) ;;
    --orders) services+=(orders) ;;
    --reviews) services+=(reviews) ;;
    --recommend) services+=(recommend) ;;
    --agent|--assistant|--guide) services+=(agent) ;;
    *) echo "用法：./stop-all.sh [--frontend|--backend|--orders|--reviews|--recommend|--agent]"; exit 1 ;;
  esac
done
if [[ ${#services[@]} -eq 0 ]]; then
  services=(orders reviews recommend backend agent frontend)
fi
exec python3 "$ROOT_DIR/scripts/services.py" stop "${services[@]}"
