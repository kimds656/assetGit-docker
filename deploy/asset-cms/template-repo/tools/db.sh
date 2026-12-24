#!/usr/bin/env sh
# asset-cms db 도구 (Git Bash·Linux). JDK 21 필요. jar 는 ~/.asset-cms/db-tools.jar (DB_TOOLS_JAR 로 바꿀 수 있음).
JAR="${DB_TOOLS_JAR:-$HOME/.asset-cms/db-tools.jar}"
[ -f "$JAR" ] || { echo "[오류] db 도구가 없습니다: $JAR (setup/dev-setup.ps1 을 먼저 실행하세요)" >&2; exit 2; }
exec java -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -jar "$JAR" "$@"
