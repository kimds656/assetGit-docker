#!/bin/sh
# 비밀값 파일(*_FILE) → 환경변수. 값은 출력하지 않는다.
set -e
if [ -n "$CMS_DB_PASSWORD_FILE" ] && [ -f "$CMS_DB_PASSWORD_FILE" ]; then
  CMS_DB_PASSWORD="$(cat "$CMS_DB_PASSWORD_FILE")"
  export CMS_DB_PASSWORD
fi
exec java $JAVA_OPTS -jar /app/app.jar "$@"
