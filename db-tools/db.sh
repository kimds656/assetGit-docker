#!/usr/bin/env sh
# asset-cms db 도구. JDK 21 필요. 드라이버 폴더는 DB_DRIVER_DIR.
DIR=$(cd "$(dirname "$0")" && pwd)
JAR="${DB_TOOLS_JAR:-$DIR/target/db-tools.jar}"
exec java -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -jar "$JAR" "$@"
