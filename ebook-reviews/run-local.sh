#!/usr/bin/env bash
# 评价中心由项目统一启动器管理，复用 Java 21 与端口清理逻辑。
set -euo pipefail
REVIEW_PROJECT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
if [[ "${EBOOK_SERVICE_CHILD:-0}" != "1" ]]; then
  exec "$REVIEW_PROJECT_DIR/run-all.sh" --reviews
fi
if [[ -n "${JAVA_HOME:-}" ]] && "$JAVA_HOME/bin/java" -version 2>&1 | head -n 1 | grep -q '"21\.'; then
  REVIEW_JAVA_HOME="$JAVA_HOME"
elif [[ -d "$REVIEW_PROJECT_DIR/.tools/jdk21" ]]; then
  REVIEW_JAVA_HOME="$(find "$REVIEW_PROJECT_DIR/.tools/jdk21" -path '*/Contents/Home' -type d -maxdepth 3 | head -n 1)"
else
  REVIEW_JAVA_HOME="$(/usr/libexec/java_home -v 21 2>/dev/null || true)"
fi
if [[ -z "$REVIEW_JAVA_HOME" ]] || ! "$REVIEW_JAVA_HOME/bin/java" -version 2>&1 | head -n 1 | grep -q '"21\.'; then
  echo "请安装 JDK 21 并设置 JAVA_HOME。" >&2
  exit 1
fi
export JAVA_HOME="$REVIEW_JAVA_HOME"
cd "$REVIEW_PROJECT_DIR/ebook-reviews"
mvn -q -DskipTests package
exec "$JAVA_HOME/bin/java" -jar target/ebook-reviews-0.0.1-SNAPSHOT.jar
