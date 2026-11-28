# Measuring

Timings come from a dedicated Windows machine; development and probe runs use macOS.
The next session to run, and how to check it, is in
[`MEASUREMENT_RUNBOOK.md`](../MEASUREMENT_RUNBOOK.md). Scripts are always started through
the interpreter (`bash script.sh`), so no `chmod` and no PowerShell execution-policy change
is needed.

## Setting up the Windows measurement machine

Commands run in Git Bash unless marked PowerShell. Package ids, URL and checksum were
checked on 2026-09-27; step 5 is not covered by the repository's tests.

1. Tools (PowerShell):

   ```
   winget install --id Git.Git -e
   winget install --id Microsoft.OpenJDK.21 -e
   winget install --id Python.Python.3.12 -e
   winget install --id GitHub.cli -e
   ```

2. Clone and data. The two settings keep line endings and file modes from marking the tree
   as modified, which the measurement wrappers refuse:

   ```
   git clone -c core.autocrlf=input -c core.fileMode=false https://github.com/tran-minh-thai/iu-auoosp.git /c/iu-auoosp
   cd /c/iu-auoosp && bash datasets/pull.sh
   python -m pip install -r tools/requirements.txt && python tools/build_baby.py
   ```

3. Maven 3.9.16 inside the checkout, where git ignores it:

   ```
   cd /c/iu-auoosp && curl -fLO https://dlcdn.apache.org/maven/maven-3/3.9.16/binaries/apache-maven-3.9.16-bin.zip
   sha512sum apache-maven-3.9.16-bin.zip
   powershell -Command "Expand-Archive apache-maven-3.9.16-bin.zip -DestinationPath ."
   PATH="/c/iu-auoosp/apache-maven-3.9.16/bin:$PATH" bash run.sh build clean
   ```

   The checksum must be
   `ed41650d42485cfc243fad22158caf9cbb5dc408ce7a09ddb94dd42a019de929ca43065bfa450612cf12bf78b5cafa3884b96c090de326ff590448c933454af3`.
   The same file is also at
   <https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/3.9.16/apache-maven-3.9.16-bin.zip>.

4. Pushing results needs a GitHub account with write access:

   ```
   gh auth login
   gh auth setup-git
   ```

5. Before each campaign (PowerShell, as administrator):

   ```
   powercfg /setactive SCHEME_MIN
   powercfg /change standby-timeout-ac 0
   powercfg /change hibernate-timeout-ac 0
   Add-MpPreference -ExclusionPath "C:\iu-auoosp"
   ```

   Then pause Windows Update for the campaign, keep the machine on mains power, close other
   applications, and run one session at a time in the foreground.

## Development machine (macOS)

```
brew install git openjdk@21 maven python@3.12 gh
git clone https://github.com/tran-minh-thai/iu-auoosp.git ~/work/iu-auoosp
cd ~/work/iu-auoosp && bash datasets/pull.sh
python3.12 -m venv ~/.venvs/iu-auoosp && ~/.venvs/iu-auoosp/bin/python -m pip install -r tools/requirements.txt
~/.venvs/iu-auoosp/bin/python tools/build_baby.py
bash run.sh build clean
```

Keep the checkout and the virtual environment outside cloud-synced folders. Runs on this
machine write to `results-probe/` and are never quoted as timings.

## Source check before building

`bash run.sh build` and `run_all_experiments.sh` run `tools/check_source_english.py` on the
working tree and on `HEAD`, and refuse to continue if either fails: published source is
English and carries no section, equation or theorem numbers of the paper. `push_results.sh`
checks `HEAD` only. A violation that is already committed blocks the build until its fix is
committed too; `IUOO_SKIP_SOURCE_CHECK=1` overrides this, and the suite records the override in
`environment.md`. `bash tools/install_hooks.sh` adds a pre-commit hook that runs the same check
on the index.

## Running a whole suite

```
IUOO_RESULTS_DIR=/tmp/iuno-results IUOO_DEDICATED_MACHINE=1 \
    bash run_all_experiments.sh
```

The suite runs every timing experiment on the databases named in the script, writes the
machine, JVM, heap and load to `environment.md`, and the exit code of every run to `runs.tsv`.
`IUOO_DATABASES` and `IUOO_EXPERIMENTS` restrict it to a subset. Set `IUOO_ABLATION_ARMS`
explicitly or unset it: an empty value means every arm, and a value left in the shell narrows
the ablation without failing; compare `arms_measured` with the rows of `raw_results.csv` before
using an ablation run.

The suite refuses to start with its own exit code when the machine has not been declared free
(10), no JDK 17 is found (11), the code is not built (12), the results directory is in a
cloud-synced folder (13), a database is missing (14), the source check fails (15), or the
source check cannot run because `python3` is missing (16).

Its results are published with `bash push_results.sh <results-directory>`, into
`iuno-results/<UTC time>-<short commit>`; a run that is already there is refused (exit code 8).
The session wrappers `run_*.sh` pull, build, measure, check and publish by themselves.
Stopping with Ctrl+C and repeating the same command resumes: finished runs are refused (exit
code 6) and an interrupted run is repeated.

## Rules for timing claims

The runners enforce or report all four:

1. No claim unless the separation verdict is `SEPARATED`.
2. At least five repetitions for an effect below 10%.
3. Arms are compared within one JVM, never across launches (the same code measured 3787 ms and
   4743 ms in two launches).
4. One arm per JVM for effects below about 20%.

Below the 10% floor the only test used is a sign test across configurations
(`TimingProtocol`). Work counters (candidates, occurrences, selector calls) do not depend on the
machine and can be compared across machines; wall-clock columns cannot.

## Result trees

Each tree declares its role in an `.artifact-tree` file, and the tools read that file rather
than the directory name; a tree without a role is refused. A run that names no results
directory writes to `results-probe/`.
