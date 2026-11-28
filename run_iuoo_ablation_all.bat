@echo off
REM SPDX-License-Identifier: MIT
setlocal EnableExtensions
title IUOO 14-arm ablation runner

rem ============================================================
rem READ BEFORE RUNNING. This is the helper used on one specific
rem measurement machine, kept here so the ablation campaign can be
rem repeated, not a portable entry point.
rem
rem   * Paths below are hardcoded for that machine. Edit REPO_WIN,
rem     REPO_BASH and MAVEN_BASH before running anywhere else.
rem   * The English-source gate is NO LONGER bypassed. This file used to
rem     append an override to tools/source_gate.sh, run, then restore it,
rem     because the gate refused this repository on this machine. That
rem     refusal was a bug in the gate -- it compared a path carrying
rem     backslashes against a list git always writes with forward slashes,
rem     so the one file exempt from the check was scanned like any other
rem     and its deliberate fixtures counted as sixteen violations. Fixed,
rem     so the reason for the bypass is gone. One run of this file never
rem     reached its restore step and the override sat in the working tree
rem     for five days across twenty-two measurement runs. A bypass that has
rem     to be undone is a bypass that will one day not be.
rem   * The portable way to run one experiment is run.sh; see README.
rem ============================================================

rem ============================================================
rem Configuration
rem ============================================================
set "REPO_WIN=C:\iu-auoosp"
set "REPO_BASH=/c/iu-auoosp"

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
echo [1/5] Pull latest code
echo ============================================================
git pull
if errorlevel 1 goto :fail_no_restore

echo.
echo ============================================================
echo [2/5] Clean build
echo ============================================================
"%BASH_EXE%" -lc "cd '%REPO_BASH%' && M='%MAVEN_BASH%'; if [ ! -f \"${M}/mvn\" ] && [ ! -f \"${M}/mvn.cmd\" ]; then if [ -f '/c/iu-auoosp/apache-maven-3.9.16/bin/mvn' ] || [ -f '/c/iu-auoosp/apache-maven-3.9.16/bin/mvn.cmd' ]; then M='/c/iu-auoosp/apache-maven-3.9.16/bin'; elif [ -f '/c/apache-maven-3.9.16/bin/mvn' ] || [ -f '/c/apache-maven-3.9.16/bin/mvn.cmd' ]; then M='/c/apache-maven-3.9.16/bin'; else echo 'ERROR: Maven 3.9.16 not found.' >&2; exit 20; fi; fi; PATH=\"${M}:$PATH\" bash run.sh build clean"
if errorlevel 1 goto :fail

echo.
echo ============================================================
echo [3/5] Run 14-arm ablation on all datasets
echo ============================================================
"%BASH_EXE%" -lc "cd '%REPO_BASH%' && IUOO_RESULTS_DIR='%RESULTS_BASH%' IUOO_DEDICATED_MACHINE=1 IUOO_EXPERIMENTS=ablation IUOO_ABLATION_ARMS='%ARMS%' IUOO_DATABASES='%DATASETS%' bash run_all_experiments.sh"
if errorlevel 1 goto :fail

echo.
echo ============================================================
echo [4/5] Verify every ablation directory has 14 rows
echo ============================================================
powershell -NoProfile -ExecutionPolicy Bypass -Command ^
  "$ErrorActionPreference='Stop';" ^
  "$dirs=Get-ChildItem -Path '%RESULTS_WIN%' -Directory -Filter 'ablation_*' -ErrorAction SilentlyContinue;" ^
  "if(-not $dirs){ Write-Host 'MISSING  No ablation_* directories found'; exit 21 };" ^
  "$bad=0;" ^
  "foreach($d in $dirs){" ^
  "  $meta=Join-Path $d.FullName 'run_meta.json';" ^
  "  $csv=Join-Path $d.FullName 'raw_results.csv';" ^
  "  if(!(Test-Path $meta) -or !(Test-Path $csv)){ Write-Host ('MISSING ' + $d.Name + ' missing run_meta.json/raw_results.csv'); $bad++; continue };" ^
  "  $m=Get-Content $meta -Raw | ConvertFrom-Json;" ^
  "  if($m.environment){ $envm=$m.environment } else { $envm=$m };" ^
  "  $rows=@(Import-Csv $csv);" ^
  "  $status=if($rows.Count -eq 14){'OK     '}else{'MISSING'};" ^
  "  Write-Host $status $envm.dataset 'arms written =' $rows.Count;" ^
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
echo [5/5] Push results
echo ============================================================
"%BASH_EXE%" -lc "cd '%REPO_BASH%' && bash push_results.sh '%RESULTS_BASH%'"
if errorlevel 1 goto :fail_no_restore

echo.
echo ============================================================
echo DONE
echo Results: %RESULTS_WIN%
echo ============================================================
exit /b 0


rem The two labels used to mean "the gate is disabled, restore it" and "it is
rem not"; with nothing left to restore they are the same. Both names are kept
rem because steps above jump to each, and renaming them would be a change with
rem no reason behind it.
:fail
:fail_no_restore
echo.
echo FAILED. Check the error above.
exit /b 1
