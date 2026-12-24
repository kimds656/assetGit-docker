@echo off
rem asset-cms db tool (Windows). Needs JDK 21.
rem The jar is downloaded by setup\dev-setup.ps1 to %USERPROFILE%\.asset-cms\db-tools.jar (override with DB_TOOLS_JAR).
rem Connection settings: %USERPROFILE%\.asset-cms\db.properties or environment variables (never in the repository).
setlocal
set "JAR=%DB_TOOLS_JAR%"
if "%JAR%"=="" set "JAR=%USERPROFILE%\.asset-cms\db-tools.jar"
if not exist "%JAR%" (
  echo [error] db tool not found: %JAR%  - run setup\dev-setup.ps1 first
  exit /b 2
)
java -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -jar "%JAR%" %*
