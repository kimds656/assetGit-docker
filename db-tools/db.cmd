@echo off
rem asset-cms db tool. Needs JDK 21. JDBC driver folder: DB_DRIVER_DIR.
set "JAR=%DB_TOOLS_JAR%"
if "%JAR%"=="" set "JAR=%~dp0target\db-tools.jar"
java -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -jar "%JAR%" %*
