#!/usr/bin/env bash
# 只停止本项目推荐中心。
set -euo pipefail
RECOMMEND_PROJECT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
exec "$RECOMMEND_PROJECT_DIR/stop-all.sh" --recommend
