#!/usr/bin/env bash
# Fetch the shared HUSPM datasets into this directory.
#
# Datasets are kept in one repository shared by several HUSPM projects rather than
# duplicated per project, so that a dataset rebuilt under the same file name cannot
# silently differ between projects.
set -euo pipefail

REPO="${HUSPM_DATASETS_REPO:-https://github.com/tran-minh-thai/huspm-datasets.git}"
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

if [[ -d "${HERE}/.git" ]]; then
  echo "Updating existing checkout in ${HERE}"
  git -C "${HERE}" pull --ff-only
else
  echo "Cloning ${REPO} into ${HERE}"
  tmp="$(mktemp -d)"
  git clone --depth 1 "${REPO}" "${tmp}/data"
  # Move the contents up, keeping this script and the README in place.
  shopt -s dotglob
  for entry in "${tmp}/data"/*; do
    name="$(basename "${entry}")"
    [[ "${name}" == "pull.sh" || "${name}" == "README.md" ]] && continue
    rm -rf "${HERE:?}/${name}"
    mv "${entry}" "${HERE}/"
  done
  rm -rf "${tmp}"
fi

echo
echo "Available datasets:"
find "${HERE}" -name '*.seq' -exec basename {} .seq \; | sort | sed 's/^/  /'
