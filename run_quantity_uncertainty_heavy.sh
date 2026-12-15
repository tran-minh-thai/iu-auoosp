#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# Propagation of the uncertainty of the measured quantities on the three large databases.
#
#   bash run_quantity_uncertainty_heavy.sh
#
# WHAT. Per database: the grid of RunQuantityUncertainty (relative standard deviation 1%, 5%, 10%,
# 20%; truncated normal and uniform; 200 draws per cell; the exact top-100 mined again on every
# perturbed database). The eight light databases ran the same grid on the development machine;
# these three are too long for it. The sequence bootstrap of the ranking comparison is NOT run
# here: on the light databases its resamples sit 0.03 to 0.10 below the point value, so its
# percentile interval does not contain the point, and it is not worth machine hours as it stands.
#
# NO TIME COLUMNS. Every output is a count, a Jaccard index or a rank correlation, and any machine
# gives the same values: the measurement machine is used for its free hours, not for its clock.
# Run it only when no timed session is running or queued.
#
# THREE STAGES, one per database, each published as soon as it passes its check:
#   ONLINE_RETAIL_II_ALL  ~5 h      ONLINE_RETAIL_II_QTY  ~15 h      FIFA  ~25 h
# Times EXTRAPOLATED from a probe on the development machine (one mining of each database), not
# measured here. The order is shortest first, so a fault shows within hours.
#
# Each (database, cell) is its own run. Every cell keeps the seed it has
# in the full grid (--cells), so the split draws exactly what one run would.
#
# Running it again continues: a finished run is skipped, an unfinished one is removed and run
# again, a published stage is not published again.
set -u

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "${ROOT}"
OUT="${QU_OUT:-/c/iuoo-quantity-uncertainty}"
# The same directory in a form Windows Python understands. Git Bash hands the
# shell an MSYS path like /c/iuoo-rna-abl, and the Python on that machine is a
# native Windows build that resolves it to nothing -- so a check written with
# the shell path found no runs and reported none, while the runs sat there and
# Java had written them under C:\\iuoo-rna-abl. cygpath -m gives C:/iuoo-rna-abl,
# which both understand; elsewhere there is no cygpath and the path is already
# right.
OUT_NATIVE="$(cygpath -m "${OUT}" 2>/dev/null || echo "${OUT}")"

# python3 first, then python. Git Bash on the measurement machine has
# "python" and often no "python3" at all, while a development machine is
# usually the other way round. tools/source_gate.sh already learned this the
# hard way; the same rule belongs here, and the fallback is version-checked
# rather than trusted by name.
if command -v python3 >/dev/null 2>&1; then
  PY=python3
elif command -v python >/dev/null 2>&1 && python -c 'import sys; sys.exit(0 if sys.version_info[0] >= 3 else 1)' 2>/dev/null; then
  PY=python
else
  echo "STOPPED: no python3 and no python 3 on PATH, so the check cannot run." >&2
  echo "         Without it nothing verifies the run, and nothing is published." >&2
  exit 6
fi
LOG="${ROOT}/run-quantity-uncertainty-$(date +%Y%m%d-%H%M%S).log"

DATABASES="${QU_DATABASES:-ONLINE_RETAIL_II_ALL ONLINE_RETAIL_II_QTY FIFA}"
CELLS="0.01:normal 0.01:uniform 0.05:normal 0.05:uniform 0.10:normal 0.10:uniform 0.20:normal 0.20:uniform"
DRAWS="${QU_DRAWS:-200}"
CP="${ROOT}/core/target/classes"

say () { printf '\n=== %s ===\n' "$*" | tee -a "${LOG}"; }
# Every stop prints the tail of the log, not a pointer to it. Four separate
# refusals in this script sent the reader to the log to find out why, and each
# was fixed on its own; this fixes the shape instead of the instance.
die () {
  printf '\nSTOPPED: %s\n' "$*" | tee -a "${LOG}"
  if [ -s "${LOG}" ]; then
    printf '\n--- last 25 lines of %s ---\n' "${LOG}"
    tail -n 25 "${LOG}" | sed 's/^/  /'
  fi
  exit 1
}

{ echo "run_quantity_uncertainty_heavy.sh"
  echo "started : $(date '+%Y-%m-%d %H:%M:%S %z')"
  echo "host    : $(hostname)"
  echo "out     : ${OUT}"; } > "${LOG}"

say "UPDATE AND BUILD"
git pull >>"${LOG}" 2>&1 || die "git pull failed. Nothing ran."
# On failure the reason goes to the screen, not only to the log. Sending a
# reader to a log to find out why a gate refused is the same mistake this script
# already made once with the dirty-tree check.
if ! PATH="${ROOT}/apache-maven-3.9.16/bin:$PATH" bash run.sh build clean >>"${LOG}" 2>&1; then
  echo "  the build step printed this:" | tee -a "${LOG}"
  tail -n 30 "${LOG}" | sed 's/^/    /'
  die "build failed. The lines above are the tail of ${LOG}.
  A refusal from the source gate is not a compiler error: it means a source file
  is not English or carries paper numbering. Run this to see it on its own:
    bash run.sh build clean"
fi
echo "  commit: $(git rev-parse --short HEAD)" | tee -a "${LOG}"
# A dirty tree makes the commit recorded beside every number describe code that
# did not run, which is worse than recording nothing: nobody thinks to ask.
#
# The refusal names the files and says what kind of difference each one has. A
# guard that only says "something is dirty" sends the reader to the log to find
# out what, and the first version of this one did exactly that.
dirty="$(git status --porcelain --untracked-files=no)"
if [ -n "${dirty}" ]; then
  { echo "  the following tracked files differ from the commit:"
    echo "${dirty}" | sed 's/^/    /'
    echo
    echo "  what kind of difference each one has:"
    git diff --name-only | while read -r f; do
      [ -n "${f}" ] || continue
      if [ -z "$(git diff --ignore-all-space -- "${f}")" ]; then
        kind="whitespace or line endings only"
      else
        kind="$(git diff --numstat -- "${f}" | awk '{print $1" added, "$2" removed"}')"
      fi
      mode_old="$(git ls-files -s -- "${f}" | awk '{print $1}')"
      printf '    %-40s %s (mode in index %s)\n' "${f}" "${kind}" "${mode_old}"
    done; } 2>&1 | tee -a "${LOG}"
  die "the working tree has uncommitted changes, so the commit stamped on these
  numbers would not describe the code that produced them.

  If the differences above are whitespace or line endings only, the fix is once
  and for all:   git config core.autocrlf input   then   git checkout -- .
  If a mode changed and nothing else:               git config core.fileMode false
  If the content really changed, commit or stash it before measuring."
fi

say "DATA -- every database must be present before anything is measured"
missing=""
for db in ${DATABASES}; do
  found=""
  for c in "datasets/${db}.seq" datasets/*/"${db}.seq"; do
    [ -f "${c}" ] && { found=1; break; }
  done
  [ -n "${found}" ] || missing="${missing} ${db}"
done
if [ -n "${missing}" ]; then
  die "no data file for:${missing}
  Nothing was measured. In this checkout run, once:
    bash datasets/pull.sh
    python -m pip install -r tools/requirements.txt
    python tools/build_baby.py
  then run this command again."
fi
echo "  all databases present" | tee -a "${LOG}"


publish_stage () {  # publish_stage <stage dir>
  local dir="$1"
  if [ -e "${dir}/.published" ]; then echo "  $(basename "${dir}"): already published" | tee -a "${LOG}"; return; fi
  bash push_results.sh "${dir}" >>"${LOG}" 2>&1 || die "publishing $(basename "${dir}") failed. See ${LOG}"
  git fetch -q origin >>"${LOG}" 2>&1 || die "results committed but could not reach the remote to confirm."
  [ "$(git rev-parse HEAD)" = "$(git rev-parse origin/main 2>/dev/null || echo none)" ] \
    || die "the results of $(basename "${dir}") are committed but NOT on the remote. Run: git push origin HEAD"
  date '+%Y-%m-%d %H:%M:%S' > "${dir}/.published"
  echo "  $(basename "${dir}") pushed: $(git log --oneline -1)" | tee -a "${LOG}"
}

# rows_in <run dir> <file>: data rows of a csv, 0 when it is missing.
rows_in () { if [ -f "$1/$2" ]; then echo $(( $(wc -l < "$1/$2") - 1 )); else echo 0; fi; }
# find_run <stage dir> <scenario> <label>: the run directories of one label (normally one).
find_run () { ls -d "$1"/"$2"_*_"$3" 2>/dev/null; }

run_unit () {  # run_unit <stage dir> <db> <scenario> <label> <expected rows> <file> <args...>
  local dir="$1" db="$2" scen="$3" label="$4" want="$5" file="$6"; shift 6
  local d n seq util
  for d in $(find_run "${dir}" "${scen}" "${label}"); do
    n="$(rows_in "${d}" "${file}")"
    if [ "${n}" = "${want}" ]; then
      echo "  ${db} ${label}: done, skipped" | tee -a "${LOG}"; return
    fi
    echo "  ${db} ${label}: unfinished run with ${n}/${want} rows, removed and run again" | tee -a "${LOG}"
    rm -rf "${d}"
  done
  if [ -f "datasets/${db}.seq" ]; then seq="datasets/${db}.seq"; util="datasets/${db}.util"
  else seq="$(ls datasets/*/"${db}.seq" | head -n 1)"; util="${seq%.seq}.util"; fi
  printf '  %s  %s %s\n' "$(date '+%H:%M:%S')" "${db}" "${label}" | tee -a "${LOG}"
  java -Xmx8g -cp "${CP}" iuauoosp.cli.RunQuantityUncertainty --sequences "${seq}" --utilities "${util}" \
      --dataset "${db}" --out "${dir}" --label "${label}" "$@" >>"${LOG}" 2>&1 \
    || echo "  ${db} ${label} exited $?; the check below says what landed." | tee -a "${LOG}"
}

check_db () {  # check_db <stage dir> <db>
  "${PY}" - "$(cygpath -m "$1" 2>/dev/null || echo "$1")" "$2" "${DRAWS}" <<'PYEOF' 2>&1 | tee -a "${LOG}"
import csv, glob, json, os, sys
d, db, draws = sys.argv[1], sys.argv[2], int(sys.argv[3])
bad = 0
def runs(scen, label):
    out = []
    for mp in glob.glob(os.path.join(d, f"{scen}_*_{label}", "run_meta.json")):
        if json.load(open(mp, encoding="utf-8")).get("dataset") == db:
            out.append(os.path.dirname(mp))
    return out
def rows(path):
    return list(csv.DictReader(open(path, encoding="utf-8-sig"))) if os.path.exists(path) else []
for cell in "0.01:normal 0.01:uniform 0.05:normal 0.05:uniform 0.10:normal 0.10:uniform 0.20:normal 0.20:uniform".split():
    u, fam = cell.split(":")
    label = "c" + u.replace(".", "") + fam[0]
    r = runs("quantity-uncertainty", label)
    rs = rows(os.path.join(r[0], "draws.csv")) if len(r) == 1 else []
    ok = (len(r) == 1 and len(rs) == draws
          and all(x["family"] == fam and abs(float(x["rel_sd"]) - float(u)) < 1e-12 for x in rs)
          and all(x["scaling_violations"] == "0" and x["certified_flips"] == "0" for x in rs))
    print(f"  {db:22s} {label:7s}: " + ("ok" if ok else f"FAIL runs={len(r)} rows={len(rs)}/{draws}"))
    bad += 0 if ok else 1
# The unperturbed AU of the fixed patterns comes from the same mining in every cell, so it must be
# identical across the eight runs; a difference means two cells ran on different data or code.
base = {}
for mp in glob.glob(os.path.join(d, "quantity-uncertainty_*", "run_meta.json")):
    if json.load(open(mp, encoding="utf-8")).get("dataset") != db:
        continue
    with open(os.path.join(os.path.dirname(mp), "au_draws.csv"), encoding="utf-8-sig") as f:
        base[os.path.basename(os.path.dirname(mp))] = sorted(
            {(x["rank"], x["pattern"], x["au_unperturbed"]) for x in csv.DictReader(f)})
same = len(base) == 8 and len({tuple(v) for v in base.values()}) == 1 and len(next(iter(base.values()))) > 0
print(f"  {db:22s} unperturbed AU of the fixed patterns: {len(base)} runs, "
      + ("identical" if same else "DIFFERENT or missing"))
bad += 0 if same else 1
print("stage complete" if bad == 0 else f"{bad} missing or failed")
sys.exit(1 if bad else 0)
PYEOF
  return "${PIPESTATUS[0]}"
}

for db in ${DATABASES}; do
  dir="${OUT}/${db}"
  mkdir -p "${dir}"
  say "STAGE ${db}  ($(date '+%H:%M:%S'))"
  if [ -e "${dir}/.published" ]; then echo "  already published, skipped" | tee -a "${LOG}"; continue; fi
  for cell in ${CELLS}; do
    u="${cell%%:*}"; fam="${cell##*:}"
    label="c${u//./}${fam:0:1}"
    run_unit "${dir}" "${db}" quantity-uncertainty "${label}" "${DRAWS}" draws.csv \
        --draws "${DRAWS}" --cells "${cell}"
  done
  say "CHECK ${db}"
  check_db "${dir}" "${db}" || die "stage ${db} does not meet its condition, so it is NOT published.
  The runs are left at ${dir}. Run this script again to retry what is missing."
  publish_stage "${dir}"
done

say "DONE  ($(date '+%H:%M:%S'), $(( SECONDS / 60 )) min total)"
echo "Every stage passed its check and is on the remote. Report back this log:" | tee -a "${LOG}"
echo "  ${LOG}" | tee -a "${LOG}"
