# SPDX-License-Identifier: MIT
"""The recorded dataset identity must not depend on the operating system.

    python3 tools/test_dataset_digest.py

Every case runs the REAL code: tools/dataset_digest.sh sourced in bash, and the
two runners (run.sh, scenarios/run_scenario.sh) executed up to the point where
they call java, with a stand-in java that prints the identity it was handed.

The two machine-dependent inputs are reproduced here rather than assumed:
  - line endings: each dataset is written once with LF and once with CRLF;
  - the checksum tool: stand-in sha256sum/shasum print either "<hex>  -" (shasum,
    macOS sha256sum) or "<hex> *-" (Git Bash sha256sum on the Windows machine).
The stand-ins are shown to be faithful first: fed through the old c1 line of
run.sh, the Windows combination must reproduce the c1 value a Windows run
actually recorded for SIGN (when SIGN is on disk), and every combination must
reproduce tools/dataset_digest.py's model of c1.

Then: one c2 value across all four combinations and both runners; a one-byte
change in either file changes it; a tool that prints garbage, or a missing file,
makes the runner refuse instead of recording an empty identity; and a run
recorded under c1 is still recognised by the duplicate-run guard.

Exits non-zero on any failure, and prints how many cases each check covered.
"""

import hashlib
import json
import os
import pathlib
import shutil
import subprocess
import sys
import tempfile

HERE = pathlib.Path(__file__).resolve().parent
REPO = HERE.parent
sys.path.insert(0, str(HERE))
import dataset_digest  # noqa: E402

# Values recorded by real runs (iuno-results / results-invariant), 2026-11-28.
RECORDED_SIGN_C1 = {("CRLF", " *-"): "c1:c576dbadb1f7438f",   # Windows, Git Bash
                    ("LF", "  -"): "c1:9c3ff35342f58c42"}     # macOS

SHIM = r'''#!/usr/bin/env python3
import hashlib, sys
marker = "MARKER"
args = [a for a in sys.argv[1:] if a not in ("-a", "256", "-b")]
if MODE == "garbage":
    print("not-a-digest")
    sys.exit(0)
if not args:
    print(hashlib.sha256(sys.stdin.buffer.read()).hexdigest() + marker + "-")
for path in args:
    with open(path, "rb") as handle:
        print(hashlib.sha256(handle.read()).hexdigest() + marker + path)
'''

FAILURES = []
COUNTS = {}


def check(name, ok, detail=""):
    COUNTS[name] = COUNTS.get(name, 0) + 1
    if not ok:
        FAILURES.append(f"{name}: {detail}")


def shim_dir(base, label, marker, mode="normal"):
    directory = base / f"bin-{label}"
    directory.mkdir()
    body = SHIM.replace('"MARKER"', repr(marker)).replace("MODE ==", repr(mode) + " ==")
    for tool in ("sha256sum", "shasum"):
        path = directory / tool
        path.write_text(body, encoding="utf-8")
        path.chmod(0o755)
    return directory


def fake_java(base):
    directory = base / "bin-java"
    directory.mkdir()
    path = directory / "java"
    path.write_text('#!/usr/bin/env bash\nfor a in "$@"; do case "$a" in '
                    '-Diuoo.*) echo "$a";; esac; done\n', encoding="utf-8")
    path.chmod(0o755)
    return directory


def env_with(*dirs, **extra):
    env = dict(os.environ)
    env["PATH"] = os.pathsep.join([str(d) for d in dirs] + [env["PATH"]])
    env.update(extra)
    return env


def bash(script, env):
    return subprocess.run(["bash", "-c", script], capture_output=True, text=True, env=env)


def shell_digest(seq, util, env):
    script = f'set -euo pipefail; . "{REPO}/tools/dataset_digest.sh"; dataset_digest "{seq}" "{util}"'
    return bash(script, env)


def old_c1(seq, util, env):
    """The c1 line of run.sh as it stood until 2026-11-28, verbatim."""
    script = ('set -euo pipefail\n'
              'if command -v shasum >/dev/null; then SHA="shasum -a 256"\n'
              'elif command -v sha256sum >/dev/null; then SHA="sha256sum"; fi\n'
              f'SEQ="{seq}"\n'
              'echo "c1:$( { $SHA < "${SEQ}"; $SHA < "${SEQ%.seq}.util"; } | $SHA | cut -c1-16 )"\n')
    return bash(script, env).stdout.strip()


def props(stdout):
    found = {}
    for line in stdout.splitlines():
        if line.startswith("-Diuoo.") and "=" in line:
            key, value = line[len("-Diuoo."):].split("=", 1)
            found[key] = value
    return found


def run_runner(which, name, data_dir, out_dir, env):
    env = dict(env, IUOO_DATA_DIR=str(data_dir), IUOO_RESULTS_DIR=str(out_dir))
    if which == "run.sh":
        command = ["bash", str(REPO / "run.sh"), "ablation", name]
    else:
        command = ["bash", str(REPO / "scenarios/run_scenario.sh"), "SC8", name]
    return subprocess.run(command, capture_output=True, text=True, env=env)


def write_pair(directory, name, seq, util, endings):
    directory.mkdir(parents=True, exist_ok=True)
    for suffix, data in ((".seq", seq), (".util", util)):
        lf = data.replace(b"\r\n", b"\n")
        (directory / (name + suffix)).write_bytes(lf if endings == "LF" else lf.replace(b"\n", b"\r\n"))


def sources():
    """Datasets to test on: the tracked COVSEG1 always, SIGN when it is on disk."""
    picked = []
    for name in ("COVSEG1", "SIGN"):
        seq, util = REPO / "datasets" / f"{name}.seq", REPO / "datasets" / f"{name}.util"
        if seq.is_file() and util.is_file():
            picked.append((name, seq.read_bytes(), util.read_bytes()))
    return picked


def main():
    if not (REPO / "core/target/classes").is_dir():
        print("core/target/classes is missing: build first (bash run.sh build); "
              "the runner cases need it", file=sys.stderr)
        return 2
    datasets = sources()
    if not datasets:
        print("no dataset available to test on", file=sys.stderr)
        return 2

    base = pathlib.Path(tempfile.mkdtemp(prefix="digest_test_"))
    try:
        tools = {"  -": shim_dir(base, "unix", "  "), " *-": shim_dir(base, "gitbash", " *")}
        java = fake_java(base)

        for name, seq, util in datasets:
            expected = dataset_digest.digest_c2_bytes(seq, util)
            c1_model = dataset_digest.c1_forms_bytes(seq, util)
            seen_c2 = set()
            seen_c1 = set()
            for endings in ("LF", "CRLF"):
                data_dir = base / f"data-{name}-{endings}"
                write_pair(data_dir, name, seq, util, endings)
                s, u = data_dir / f"{name}.seq", data_dir / f"{name}.util"
                for marker, shims in tools.items():
                    env = env_with(shims, java)
                    label = f"{name} {endings} {marker!r}"

                    # The stand-in tools reproduce c1 as the machines computed it.
                    c1 = old_c1(s, u, env)
                    seen_c1.add(c1)
                    check("stand-in reproduces the c1 model", c1 == c1_model[(endings, marker)],
                          f"{label}: {c1} vs {c1_model[(endings, marker)]}")
                    if name == "SIGN" and (endings, marker) in RECORDED_SIGN_C1:
                        check("stand-in reproduces a recorded c1 value",
                              c1 == RECORDED_SIGN_C1[(endings, marker)], f"{label}: {c1}")

                    # The helper itself.
                    result = shell_digest(s, u, env)
                    value = result.stdout.strip()
                    seen_c2.add(value)
                    check("helper equals the Python scheme", value == expected,
                          f"{label}: {value!r} vs {expected} ({result.stderr.strip()})")

                    # Both runners, end to end, as far as the java call.
                    for which in ("run.sh", "run_scenario.sh"):
                        out_dir = base / f"out-{which}-{name}-{endings}-{shims.name}"
                        out_dir.mkdir()
                        ran = run_runner(which, name, data_dir, out_dir, env)
                        recorded = props(ran.stdout).get("dataset_sha256", "")
                        seen_c2.add(recorded)
                        check(f"{which} records the c2 value",
                              ran.returncode == 0 and recorded == expected,
                              f"{label}: exit {ran.returncode}, {recorded!r} ({ran.stderr.strip()[-200:]})")

            check("c2 is one value across line endings, tools and runners", seen_c2 == {expected},
                  f"{name}: {sorted(seen_c2)}")
            # Why c2 exists: the same data had four c1 identities.
            check("c1 differed across the same combinations", len(seen_c1) == 4,
                  f"{name}: {sorted(seen_c1)}")

            # Fault injection: a one-byte change in either file must change c2.
            env = env_with(tools["  -"], java)
            for target in ("seq", "util"):
                data_dir = base / f"fault-{name}-{target}"
                damaged_seq, damaged_util = bytearray(seq), bytearray(util)
                victim = damaged_seq if target == "seq" else damaged_util
                position = next(i for i in range(len(victim) - 1, -1, -1)
                                if chr(victim[i]).isdigit())
                victim[position] = ord("1") if victim[position] != ord("1") else ord("2")
                write_pair(data_dir, name, bytes(damaged_seq), bytes(damaged_util), "LF")
                changed = shell_digest(data_dir / f"{name}.seq", data_dir / f"{name}.util", env)
                landed = (bytes(damaged_seq) != seq) or (bytes(damaged_util) != util)
                check("one-byte change lands", landed, f"{name} {target}")
                check("one-byte change changes c2",
                      changed.returncode == 0 and changed.stdout.strip() != expected,
                      f"{name} {target}: {changed.stdout.strip()}")

        # Loud failure: a tool printing garbage, and a missing file.
        name, seq, util = datasets[0]
        data_dir = base / f"data-{name}-LF"
        garbage = shim_dir(base, "garbage", "  ", mode="garbage")
        bad = shell_digest(data_dir / f"{name}.seq", data_dir / f"{name}.util", env_with(garbage, java))
        check("garbage tool output is refused", bad.returncode != 0 and not bad.stdout.strip(),
              f"exit {bad.returncode}, {bad.stdout!r}")
        missing = shell_digest(data_dir / "absent.seq", data_dir / "absent.util", env_with(tools["  -"], java))
        check("missing file is refused", missing.returncode != 0, f"exit {missing.returncode}")
        for which in ("run.sh", "run_scenario.sh"):
            out_dir = base / f"out-garbage-{which}"
            out_dir.mkdir()
            ran = run_runner(which, name, data_dir, out_dir, env_with(garbage, java))
            check(f"{which} refuses on garbage tool output",
                  ran.returncode != 0 and "dataset_sha256" not in ran.stdout,
                  f"exit {ran.returncode}: {ran.stdout.strip()[-200:]}")

        # The duplicate-run guard still recognises a run recorded under c1.
        env = env_with(tools[" *-"], java)
        crlf_dir = base / f"data-{name}-CRLF"
        out_dir = base / "out-guard"
        out_dir.mkdir()
        first = run_runner("run.sh", name, crlf_dir, out_dir, env)
        code = props(first.stdout).get("code_sha256", "")
        c1 = dataset_digest.c1_forms_bytes(seq, util)[("CRLF", " *-")]
        legacy_key = hashlib.sha256(f"ablation {name}|{c1}|{code}".encode()).hexdigest()[:16]
        prior = out_dir / "ablation_prior"
        prior.mkdir()
        (prior / "run_meta.json").write_text(json.dumps({"run_key": legacy_key, "dataset_sha256": c1},
                                                        indent=2), encoding="utf-8")
        (prior / "raw_results.csv").write_text("x\n1\n", encoding="utf-8")
        again = run_runner("run.sh", name, crlf_dir, out_dir, env)
        check("run.sh refuses a run already recorded under c1",
              bool(code) and again.returncode == 6, f"exit {again.returncode}: {again.stderr.strip()[-200:]}")
        # And the guard is not a nod: with the prior run removed it runs again.
        shutil.rmtree(prior)
        third = run_runner("run.sh", name, crlf_dir, out_dir, env)
        check("run.sh runs when no prior run exists", third.returncode == 0, f"exit {third.returncode}")
    finally:
        shutil.rmtree(base, ignore_errors=True)

    print(f"datasets tested: {', '.join(n for n, _, _ in datasets)}")
    for name, count in COUNTS.items():
        print(f"  {count:3d} case(s)  {name}")
    if FAILURES:
        print(f"\nFAILED ({len(FAILURES)}):")
        for failure in FAILURES:
            print("  " + failure)
        return 1
    print("\nall passed")
    return 0


if __name__ == "__main__":
    sys.exit(main())
