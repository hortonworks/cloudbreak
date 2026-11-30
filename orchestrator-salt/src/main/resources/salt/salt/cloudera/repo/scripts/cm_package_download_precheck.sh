#!/usr/bin/env bash
# cm_package_download_precheck.sh
# Checks the prerequisites of the Cloudera Manager package download before it is started by the salt state.
# Usage: cm_package_download_precheck.sh <repo-id> <base-url> <package-spec>...
#   A package spec is name-version-release, e.g. cloudera-manager-agent-7.13.2.100-81323056.el9
# This script:
#  - checks that the repository is reachable
#  - checks that every package is available in the repository for the operating system of the node
#  - checks that the dnf cache mount has enough free space for the packages which are not downloaded yet
# On failure exactly one human-readable line is printed to stderr and the exit code is non-zero:
#  1 - repository is not reachable or cannot be queried, 2 - package is missing, 3 - not enough disk space

set -o nounset
set -o pipefail

CACHE_DIR="/var/cache/dnf"

if [ "$#" -lt 3 ]; then
  echo "Usage: $0 <repo-id> <base-url> <package-spec>..." >&2
  exit 64
fi

REPO_ID="$1"
BASE_URL="$2"
shift 2
PACKAGES=("$@")

declare -A PACKAGE_ARCH
declare -A PACKAGE_SIZE

fail() {
  local exit_code="$1"
  shift
  echo "$*" >&2
  exit "$exit_code"
}

extract_reason() {
  local output="$1"
  local reason
  reason=$(grep -m1 -E 'Curl error \([0-9]+\)|Status code: [0-9]+' <<< "$output" | sed -E 's/^[[:space:]]*-[[:space:]]*//')
  [ -z "$reason" ] && reason=$(grep -m1 '^Error:' <<< "$output")
  [ -z "$reason" ] && reason=$(grep -v '^[[:space:]]*$' <<< "$output" | tail -n 1)
  echo "$reason"
}

describe_repository_failure() {
  local output="$1"
  local curl_code
  curl_code=$(sed -nE 's/.*Curl error \(([0-9]+)\).*/\1/p' <<< "$output" | head -n 1)
  if [ "$curl_code" = "6" ]; then
    echo "Cannot resolve the host name of the Cloudera Manager repository ${BASE_URL}. Check the DNS settings of the node."
  elif [ "$curl_code" = "7" ] || [ "$curl_code" = "28" ]; then
    echo "Cannot connect to the Cloudera Manager repository ${BASE_URL}. Check the outbound firewall rules and the proxy settings of the environment."
  elif grep -qE 'Status code: (401|403)' <<< "$output"; then
    echo "Access to the Cloudera Manager repository ${BASE_URL} was denied. Check the Cloudera Manager repository credentials."
  elif grep -q 'Status code: 404' <<< "$output"; then
    echo "The Cloudera Manager repository was not found at ${BASE_URL}. Check the Cloudera Manager repository URL of the target image."
  elif [[ "$curl_code" =~ ^(35|51|58|60)$ ]]; then
    echo "TLS connection to the Cloudera Manager repository ${BASE_URL} failed. Check the proxy and certificate settings of the node."
  else
    echo "Failed to load the Cloudera Manager repository ${BASE_URL}."
  fi
}

check_repository() {
  local output
  if ! output=$(dnf makecache --refresh --disablerepo='*' --enablerepo="$REPO_ID" --setopt="${REPO_ID}.skip_if_unavailable=False" --setopt=retries=3 2>&1); then
    fail 1 "$(describe_repository_failure "$output") Reason: $(extract_reason "$output")"
  fi
}

check_packages() {
  local found spec line arch size
  local missing=()
  if ! found=$(dnf repoquery -q -C --disablerepo='*' --enablerepo="$REPO_ID" \
    --qf '%{name}-%{version}-%{release} %{arch} %{downloadsize}' "${PACKAGES[@]}" 2>&1); then
    fail 1 "Failed to query the Cloudera Manager repository ${BASE_URL}. Reason: $(extract_reason "$found")"
  fi
  for spec in "${PACKAGES[@]}"; do
    line=$(awk -v spec="$spec" '$1 == spec {print; exit}' <<< "$found")
    if [ -z "$line" ]; then
      missing+=("$spec")
    else
      read -r _ arch size <<< "$line"
      PACKAGE_ARCH["$spec"]="$arch"
      PACKAGE_SIZE["$spec"]="$size"
    fi
  done
  if [ "${#missing[@]}" -gt 0 ]; then
    fail 2 "The Cloudera Manager repository ${BASE_URL} does not contain $(printf '%s, ' "${missing[@]}" | sed 's/, $//') for the operating system of this node" \
      "(el$(rpm -E %rhel) $(uname -m)). Check that the Cloudera Manager repository of the target image matches the operating system of the nodes."
  fi
}

is_downloaded() {
  local file_name="$1"
  local size="$2"
  [ -n "$(find "$CACHE_DIR" -type f -path "$CACHE_DIR/*/packages/*" -name "$file_name" -size "${size}c" -print -quit 2>/dev/null)" ]
}

bytes_to_download() {
  local needed=0
  local spec
  for spec in "${!PACKAGE_SIZE[@]}"; do
    if ! is_downloaded "${spec}.${PACKAGE_ARCH[$spec]}.rpm" "${PACKAGE_SIZE[$spec]}"; then
      needed=$((needed + PACKAGE_SIZE[$spec]))
    fi
  done
  echo "$needed"
}

human_readable() {
  numfmt --to=iec "$1"
}

check_disk_space() {
  local needed free_kb free mount
  needed=$(bytes_to_download)
  read -r free_kb mount < <(df -Pk "$CACHE_DIR" | awk 'NR == 2 {print $4, $6}')
  free=$((free_kb * 1024))
  if [ "$needed" -gt "$free" ]; then
    fail 3 "Not enough free disk space on ${mount} (dnf cache ${CACHE_DIR}) to download the Cloudera Manager packages:" \
      "$(human_readable "$needed") needed, $(human_readable "$free") available. Free up disk space on the node and retry."
  fi
  echo "Cloudera Manager repository ${BASE_URL} is reachable, all packages are available," \
    "$(human_readable "$needed") to download, $(human_readable "$free") free on ${mount}."
}

check_repository
check_packages
check_disk_space
