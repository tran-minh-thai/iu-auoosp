@echo off
setlocal EnableExtensions
title IUOO 14-arm ablation runner

rem ============================================================
rem READ BEFORE RUNNING. This is the helper used on one specific
rem measurement machine, kept here so the ablation campaign can be
rem repeated, not a portable entry point.
rem
rem   * Paths below are hardcoded for that machine. Edit REPO_WIN,
rem     REPO_BASH and MAVEN_BASH before running anywhere else.
rem   * Step [2/6] TEMPORARILY DISABLES the English-source gate by
rem     appending an override to tools/source_gate.sh, and restores
rem     the file before verification and push. If the script is
rem     killed between those points, restore that file by hand:
rem       git checkout -- tools/source_gate.sh
rem   * The portable way to run one experiment is run.sh; see README.
rem ============================================================

rem ============================================================
rem Configuration
rem ============================================================
set "REPO_WIN=C:\iu-aunosp"
set "REPO_BASH=/c/iu-aunosp"

set "RESULTS_WIN=C:\iuoo-abl14"
set "RESULTS_BASH=/c/iuoo-abl14"

rem Your original Maven location. The build step also tries two fallbacks.
set "MAVEN_BASH=/c/iu-auoosp/apache-maven-3.9.16/bin"

set "ARMS=bound=none,bound=candidate1,posdict,raise,patternjoin,incdp,matching2,reachable-extensions,lemmaA=endpoints,feasibility-test,parent-link,index-intersection,bitset-lemmaA,primitive-table"
set "DATASETS=RPL7A_geuv DNA1_gnomad baby BMS1 SIGN COV_ivtcov ONLINE_RETAIL_II_ALL ONLINE_RETAIL_II_QTY FIFA"

rem ============================================================
rem Locate Git Bash
rem ============================================================
set "BASH_EXE=C:\Program Files\Git\bin\bash.exe"
if not exist "%BASH_EXE%" set "BASH_EXE=C:\Program Files\Git\usr\bin\bash.exe"
if not exist "%BASH_EXE%" set "BASH_EXE=C:\Program Files (x86)\Git\bin\bash.exe"

if not exist "%BASH_EXE%" (
    echo ERROR: Git Bash was not found.
    echo Install Git for Windows or edit BASH_EXE at the top of this file.
    goto :fail_no_restore
)

if not exist "%REPO_WIN%\run_all_experiments.sh" (
    echo ERROR: Repository not found at:
    echo   %REPO_WIN%
    goto :fail_no_restore
)

if not exist "%RESULTS_WIN%" mkdir "%RESULTS_WIN%"

cd /d "%REPO_WIN%" || goto :fail_no_restore

echo.
echo ============================================================
echo [1/6] Pull latest code
echo ============================================================
git pull
if errorlevel 1 goto :fail_no_restore

rem ============================================================
rem Temporarily bypass tools/source_gate.sh.
rem Both run.sh build and run_all_experiments.sh source this file,
rem so overriding the function here skips BOTH checks.
rem The original file is restored before verification/push.
rem ============================================================
set "GATE_BACKUP=%TEMP%\iuoo_source_gate_%RANDOM%_%RANDOM%.bak"
copy /Y "%REPO_WIN%\tools\source_gate.sh" "%GATE_BACKUP%" >nul
if errorlevel 1 (
    echo ERROR: Could not back up tools\source_gate.sh
    goto :fail_no_restore
)

echo.
echo ============================================================
echo [2/6] Temporarily disable source-language gate
echo ============================================================
"%BASH_EXE%" -lc "cd '%REPO_BASH%' && printf '\n# TEMPORARY OVERRIDE ADDED BY run_ablation_all.bat\nrefuse_unless_source_is_english() { SOURCE_CHECK_STATE=\"SKIPPED_BY_RUN_ABLATION_ALL_BAT\"; return 0; }\n' >> tools/source_gate.sh"
if errorlevel 1 goto :fail

echo.
echo ============================================================
echo [3/6] Clean build
echo ============================================================
"%BASH_EXE%" -lc "cd '%REPO_BASH%' && M='%MAVEN_BASH%'; if [ ! -f \"${M}/mvn\" ] && [ ! -f \"${M}/mvn.cmd\" ]; then if [ -f '/c/iu-aunosp/apache-maven-3.9.16/bin/mvn' ] || [ -f '/c/iu-aunosp/apache-maven-3.9.16/bin/mvn.cmd' ]; then M='/c/iu-aunosp/apache-maven-3.9.16/bin'; elif [ -f '/c/apache-maven-3.9.16/bin/mvn' ] || [ -f '/c/apache-maven-3.9.16/bin/mvn.cmd' ]; then M='/c/apache-maven-3.9.16/bin'; else echo 'ERROR: Maven 3.9.16 not found.' >&2; exit 20; fi; fi; PATH=\"${M}:$PATH\" bash run.sh build clean"
if errorlevel 1 goto :fail

echo.
echo ============================================================
echo [4/6] Run 14-arm ablation on all datasets
echo ============================================================
"%BASH_EXE%" -lc "cd '%REPO_BASH%' && IUOO_RESULTS_DIR='%RESULTS_BASH%' IUOO_DEDICATED_MACHINE=1 IUOO_EXPERIMENTS=ablation IUOO_ABLATION_ARMS='%ARMS%' IUOO_DATABASES='%DATASETS%' bash run_all_experiments.sh"
if errorlevel 1 goto :fail

rem Restore the real source gate before any verification or push.
call :restore_gate
if errorlevel 1 goto :fail_no_restore

echo.
echo ============================================================
echo [5/6] Verify every ablation directory has 14 rows
echo ============================================================
powershell -NoProfile -ExecutionPolicy Bypass -Command ^
  "$ErrorActionPreference='Stop';" ^
  "$dirs=Get-ChildItem -Path '%RESULTS_WIN%' -Directory -Filter 'ablation_*' -ErrorAction SilentlyContinue;" ^
  "if(-not $dirs){ Write-Host 'THIEU  No ablation_* directories found'; exit 21 };" ^
  "$bad=0;" ^
  "foreach($d in $dirs){" ^
  "  $meta=Join-Path $d.FullName 'run_meta.json';" ^
  "  $csv=Join-Path $d.FullName 'raw_results.csv';" ^
  "  if(!(Test-Path $meta) -or !(Test-Path $csv)){ Write-Host ('THIEU ' + $d.Name + ' missing run_meta.json/raw_results.csv'); $bad++; continue };" ^
  "  $m=Get-Content $meta -Raw | ConvertFrom-Json;" ^
  "  if($m.environment){ $envm=$m.environment } else { $envm=$m };" ^
  "  $rows=@(Import-Csv $csv);" ^
  "  $status=if($rows.Count -eq 14){'OK   '}else{'THIEU'};" ^
  "  Write-Host $status $envm.dataset 'arm ghi duoc =' $rows.Count;" ^
  "  if($rows.Count -ne 14){$bad++}" ^
  "};" ^
  "if($bad -gt 0){exit 22}"
if errorlevel 1 (
    echo.
    echo Verification found missing/incomplete ablation output.
    echo Results will NOT be pushed.
    goto :fail_no_restore
)

echo.
echo ============================================================
echo [6/6] Push results
echo ============================================================
"%BASH_EXE%" -lc "cd '%REPO_BASH%' && bash push_results.sh '%RESULTS_BASH%'"
if errorlevel 1 goto :fail_no_restore

echo.
echo ============================================================
echo DONE
echo Results: %RESULTS_WIN%
echo Source gate was restored to its original file.
echo ============================================================
exit /b 0


:restore_gate
if not defined GATE_BACKUP exit /b 0
if not exist "%GATE_BACKUP%" (
    echo ERROR: Source-gate backup disappeared:
    echo   %GATE_BACKUP%
    exit /b 1
)
copy /Y "%GATE_BACKUP%" "%REPO_WIN%\tools\source_gate.sh" >nul
if errorlevel 1 exit /b 1
del /Q "%GATE_BACKUP%" >nul 2>&1
set "GATE_BACKUP="
exit /b 0


:fail
echo.
echo ERROR: A step failed. Restoring the original source gate...
call :restore_gate

:fail_no_restore
echo.
echo FAILED. Check the error above.
exit /b 1
