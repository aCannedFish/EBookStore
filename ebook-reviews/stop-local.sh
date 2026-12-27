#!/usr/bin/env bash
# 只停止本项目评价中心。
set -euo pipefail
REVIEW_PROJECT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
exec "$REVIEW_PROJECT_DIR/stop-all.sh" --reviews
