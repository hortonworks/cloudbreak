#!/usr/bin/env python3

import os
import shutil
import subprocess
import sys

CIPA_METRICS_PATH = os.environ.get("CIPA_METRICS_PATH", "/var/lib/node_exporter/files/cipa.prom")
CIPA_CONFIG_PATH = os.environ.get("CIPA_CONFIG_PATH", "/root/.config/checkipaconsistency")
# Current images install cipa into a virtualenv, older ones with a global pip install into /usr/local/bin.
# The /usr/bin/cipa wrapper of the virtualenv is not used, because it does not return the exit code of cipa.
CIPA_BIN_PATHS = os.environ.get("CIPA_BIN_PATHS", "/opt/cipa_venv/bin/cipa:/usr/local/bin/cipa").split(":")
CIPA_TIMEOUT_SECONDS = int(os.environ.get("CIPA_TIMEOUT_SECONDS", "300"))
COLLECTOR_UP_METRIC = """# HELP cipa_collector_up Whether the cipa consistency metrics could be collected.
# TYPE cipa_collector_up gauge
cipa_collector_up %d
"""

def find_cipa_bin():
    for cipa_bin_path in CIPA_BIN_PATHS:
        if os.access(cipa_bin_path, os.X_OK):
            return cipa_bin_path
    return None

def run_cipa(cipa_bin, *args):
    return subprocess.run([cipa_bin] + list(args),
                          stdin=subprocess.DEVNULL,
                          stdout=subprocess.PIPE,
                          stderr=subprocess.PIPE,
                          universal_newlines=True,
                          timeout=CIPA_TIMEOUT_SECONDS)

def supports_metrics_output(cipa_bin):
    return "--output" in run_cipa(cipa_bin, "--help").stdout

def write_metrics(metrics):
    cipa_metrics_temp_path = "%s.%s" % (CIPA_METRICS_PATH, os.getpid())
    with open(cipa_metrics_temp_path, "w") as f:
        f.write(metrics)
    shutil.move(cipa_metrics_temp_path, CIPA_METRICS_PATH)

def collect_metrics():
    cipa_bin = find_cipa_bin()
    if cipa_bin is None or not os.path.exists(CIPA_CONFIG_PATH):
        print("[SKIP] cipa tool is required (with root config). Checked cipa paths: %s" % ", ".join(CIPA_BIN_PATHS))
        return 0, None
    try:
        if not supports_metrics_output(cipa_bin):
            print("[SKIP] OpenMetrics format output is not supported by %s" % cipa_bin)
            return 0, None
        result = run_cipa(cipa_bin, "--output", "metrics")
    except (OSError, subprocess.SubprocessError) as err:
        print("Executing cipa command failed: %s" % str(err))
        return 1, None
    if result.returncode != 0 or not result.stdout.strip():
        print("Executing cipa command failed with exit code %d: %s" % (result.returncode, result.stderr))
        return 1, None
    return 0, result.stdout

def main():
    exit_code, cipa_metrics = collect_metrics()
    if cipa_metrics:
        write_metrics(cipa_metrics.rstrip("\n") + "\n" + COLLECTOR_UP_METRIC % 1)
    else:
        write_metrics(COLLECTOR_UP_METRIC % 0)
    sys.exit(exit_code)

if __name__ == "__main__":
    main()
