@echo off
setlocal
cd /d "%~dp0"

call :set_java_home || exit /b 1
where mvn >nul 2>nul || (echo [ERROR] Maven not found. Install Maven and add mvn to PATH.& exit /b 1)
if exist target\classes attrib -R "target\classes\*" /S /D 2>nul

echo Starting simulated file system at http://localhost:8080/
call mvn spring-boot:run
exit /b %errorlevel%

:set_java_home
if defined JAVA_HOME if exist "%JAVA_HOME%\bin\java.exe" exit /b 0

set "JAVA_HOME="
where java >nul 2>nul || (
  echo [ERROR] Java 21 or newer not found. Set JAVA_HOME or add java to PATH.
  exit /b 1
)
exit /b 0
