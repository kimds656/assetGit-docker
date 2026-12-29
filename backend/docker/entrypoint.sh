#!/bin/sh
# 비밀값 파일(*_FILE) → 환경변수. 값은 출력하지 않는다.
set -e
if [ -n "$ASSETGIT_DB_PASSWORD_FILE" ] && [ -f "$ASSETGIT_DB_PASSWORD_FILE" ]; then
  ASSETGIT_DB_PASSWORD="$(cat "$ASSETGIT_DB_PASSWORD_FILE")"
  export ASSETGIT_DB_PASSWORD
fi
exec java $JAVA_OPTS -jar /app/app.jar "$@"
