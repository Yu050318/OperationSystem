@echo off
setlocal
cd /d "%~dp0"

call :set_java_home || exit /b 1
where mvn >nul 2>nul || (echo [ERROR] Maven not found. Install Maven and add mvn to PATH.& exit /b 1)
if exist target attrib -R "target\*" /S /D 2>nul

echo Running tests and packaging the application...
call mvn -B clean package
if errorlevel 1 exit /b %errorlevel%

echo Starting packaged application at http://localhost:8080/
java -jar "target\simulated-file-system-1.0.0.jar"
exit /b %errorlevel%

:set_java_home
if defined JAVA_HOME if exist "%JAVA_HOME%\bin\java.exe" exit /b 0

set "JAVA_HOME="
where java >nul 2>nul || (
  echo [ERROR] Java 21 or newer not found. Set JAVA_HOME or add java to PATH.
  exit /b 1
)
exit /b 0
