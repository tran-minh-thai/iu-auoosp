#!/usr/bin/env bash
# Chay TRON BO thuc nghiem hieu nang tren MAY DOC LAP.
#
# Do NOT run this on a machine with an interactive session open. Every timing produced
# in such a session is a PROBE, never an experiment, and has to be measured again here.
#
# Script nay:
#   1. Refuse early (JDK, free space, whether the results directory is a network mount)
#   2. WRITE THE ENVIRONMENT RECORD automatically -- the independent-machine protocol
#      wants it BEFORE the run, and what is automatic cannot be forgotten
#   3. Chay 8 kich ban hieu nang, moi kich ban >= 5 lan lap
#   4. Ghi mot so ghi chep de tra nguoc
#
# CHOOSING THE DATASETS is a RESEARCH DECISION, not a technical detail.
# The `datasets:` field is EMPTY for most scenarios in scenarios.yaml, so it must be chosen.
# Chon theo vai trong DANH_MUC_DU_LIEU.md: mot bo cho MOI NGUON PHAN BIET co luong
# Chosen so the timing table covers every regime rather than repeating one source:
#   OnlineRetail   — ban le, bang chu lon, chuoi dai      (nguon 1)
#   Yoochoose      — ban le, chuoi rat ngan               (nguon 2)
#   COV_ivtcov     — NC_045512.2, mot chuoi dai           (nguon 3)
#   DNA1_gnomad    — AL158070.11, cv rat thap             (nguon 4)
#   RPL7A_geuv     — RPL7A, cv cao                        (nguon 5)
# SC40 (baseline ngoai) chay tren SDB6 — du lieu do CHINH MAUE-Miner phat hanh,
# that is, a comparison on the baseline's own ground.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${ROOT}"

BO_THAT=(OnlineRetail Yoochoose COV_ivtcov DNA1_gnomad RPL7A_geuv)
KICH_BAN_THAT=(SC4 SC5 SC6 SC7 SC8 SC11 SC34)
LAP="${IUOO_REPETITIONS:-5}"

RESULTS="${IUOO_RESULTS_DIR:-${ROOT}/results}"
SUITE="THUCNGHIEM_$(date -u +%Y%m%d-%H%M%S)"
OUT="${RESULTS}/${SUITE}"

echo "=== CHAN TRUOC ==="

# DECLARE it, do not GUESS it. The first version inspected environment variables to
# detect an interactive session; injecting a fault showed it NEVER FIRED -- the real
# names differ from the guessed ones, and that list changes anyway. A guard built on
# guessed variable names is a guard that stays silent exactly when it is needed. So
# the operator asserts it, and the assertion is written into the environment record.
if [[ "${IUOO_MAY_DOC_LAP:-}" != "1" ]]; then
  cat >&2 <<'HET'
REFUSED: this has not been declared an INDEPENDENT MACHINE.

Every timing produced in an interactive session is a PROBE, not an experiment, and a
script cannot detect that reliably from the inside. So it has to be declared:

    IUOO_MAY_DOC_LAP=1 bash scenarios/chay_thuc_nghiem.sh

Set this only when the machine is NOT running an interactive session and nothing else
heavy. The assertion is recorded in environment.md.
HET
  exit 10
fi

command -v java >/dev/null || { echo "REFUSED: no java on PATH" >&2; exit 11; }
JV="$(java -version 2>&1 | head -1)"
JMAJOR="$(java -version 2>&1 | head -1 | sed -E 's/.*"([0-9]+).*/\1/')"
[[ "${JMAJOR}" -ge 17 ]] || { echo "TU CHOI: can JDK >= 17, dang co ${JV}" >&2; exit 11; }

[[ -d "${ROOT}/core/target/classes" ]] || {
  echo "TU CHOI: chua dung. Chay:  (cd core && mvn -q clean package)" >&2; exit 12; }

# A syncing mount swallows files SILENTLY -- it happened five times with a cloud drive.
#
# TWO DETECTIONS WERE TRIED AND BOTH FAILED, recorded so nobody tries them again:
#   1. Checking the DEVICE NAME through `df` -- does NOT catch it: the cloud drive
#      presents as a local filesystem mounted under the system data volume.
#   2. Writing 1 MB and reading it back -- also does NOT catch it: the drive keeps the
#      file intact under that test. The failure appears only with the writer's own
#      access pattern and does not reproduce with a simple write.
# So it falls back to the simplest thing that holds for the known case: MATCH THE
# PATH STRING. That is not general, and this comment says so rather than hiding it.
case "${RESULTS}" in
  *"My Drive"*|*"Google Drive"*|*CloudStorage*|*Dropbox*|*"iCloud Drive"*|*OneDrive*)
    cat >&2 <<HET
TU CHOI: thu muc ket qua nam trong thu muc dong bo dam may:
  ${RESULTS}

This mount swallowed the writer's output SILENTLY five times (0-byte files).
Run against a local disk and copy across afterwards:

    IUOO_RESULTS_DIR=/tmp/iuno-results IUOO_MAY_DOC_LAP=1 bash scenarios/chay_thuc_nghiem.sh

Neu ban CHAC thu muc nay an toan, dat them IUOO_BO_QUA_KIEM_MOUNT=1.
HET
    [[ "${IUOO_BO_QUA_KIEM_MOUNT:-}" == "1" ]] || exit 13;;
esac

for b in "${BO_THAT[@]}" SDB6; do
  find "${ROOT}/data" -name "${b}.seq" -print -quit | grep -q . || {
    echo "REFUSED: dataset '${b}' not found" >&2; exit 14; }
done

mkdir -p "${OUT}"

echo "=== BAN GHI MOI TRUONG (§3) ==="
{
  echo "# Ban ghi moi truong — ${SUITE}"
  echo
  echo "| muc | gia tri |"
  echo "|---|---|"
  echo "| may | $(uname -m) · $( (sysctl -n machdep.cpu.brand_string 2>/dev/null || grep -m1 'model name' /proc/cpuinfo 2>/dev/null | cut -d: -f2-) | sed 's/^ *//') |"
  echo "| so loi | $( (sysctl -n hw.ncpu 2>/dev/null || nproc) ) |"
  echo "| RAM | $( (sysctl -n hw.memsize 2>/dev/null | awk '{printf "%.0f GB", $1/1073741824}') || free -h 2>/dev/null | awk 'NR==2{print $2}') |"
  echo "| he dieu hanh | $(uname -sr) |"
  echo "| JVM | ${JV} |"
  echo "| memory setting | default of run_scenario.sh |"
  echo "| so lan lap | ${LAP} |"
  echo "| thu muc ket qua | ${RESULTS} |"
  echo "| bat dau | $(date -u +%Y-%m-%dT%H:%M:%SZ) |"
  echo "| nguoi chay | ${USER:-?}@$(hostname) |"
  echo "| khang dinh may doc lap | IUOO_MAY_DOC_LAP=1 (nguoi chay tu khai) |"
  echo "| syncing-directory check | passed: path matches no cloud pattern |"
  echo
  echo "## Tai luc luc bat dau"
  echo '```'
  uptime
  echo '```'
  echo
  echo "> **Fill in by hand:** was the machine running anything else during the run?  __________"
} > "${OUT}/environment.md"
cat "${OUT}/environment.md"

echo
echo "=== CHAY ==="
NHAT_KY="${OUT}/so_ghi_chep.tsv"
printf "kich_ban\tbo_du_lieu\tma_thoat\tthoi_diem\n" > "${NHAT_KY}"

chay () {
  local sc="$1" bo="$2"; shift 2
  echo "--- ${sc} / ${bo} ---"
  local ma=0
  IUOO_RESULTS_DIR="${RESULTS}" bash scenarios/run_scenario.sh "${sc}" "${bo}" \
      --repetitions "${LAP}" "$@" 2>&1 | tee -a "${OUT}/dau_ra.log" || ma=$?
  printf "%s\t%s\t%s\t%s\n" "${sc}" "${bo}" "${ma}" "$(date -u +%H:%M:%S)" >> "${NHAT_KY}"
}

for sc in "${KICH_BAN_THAT[@]}"; do
  for bo in "${BO_THAT[@]}"; do
    chay "${sc}" "${bo}"
  done
done

# External-baseline comparison, on the baseline authors' own data.
chay SC40 SDB6 --baseline maue-java \
  --maue-sequences third_party/maue/DataSets/SDB6.txt \
  --maue-utilities third_party/maue/DataSets/SDB6_NoExt.txt \
  --min-eau 1500 --max-time-seconds 10800

echo
echo "=== XONG ==="
echo "  ban ghi moi truong : ${OUT}/environment.md"
echo "  so ghi chep        : ${NHAT_KY}"
echo "  dau ra day du      : ${OUT}/dau_ra.log"
echo
echo "NEXT -- do not skip:"
echo "  1. Fill in the 'anything else running' line in environment.md"
echo "  2. Doi chieu ma thoat khac 0 trong so ghi chep truoc khi trich bat ky so nao"
echo "  3. Moi tuyen bo hieu nang phai qua BON QUY TAC (§4 CHAY_TREN_MAY_DOC_LAP.md):"
echo "     phan quyet SEPARATED · >= 5 lan lap · A/B cung mot JVM · mot arm moi JVM"
