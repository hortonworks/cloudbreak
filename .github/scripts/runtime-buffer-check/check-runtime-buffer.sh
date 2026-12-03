#!/usr/bin/env bash
# Keeps cb.runtimes.latest in CONFIG_FILE at least MIN_HEADROOM patch versions ahead of the newest runtime in the
# test image catalog (the one QA works against), so a new CR never waits for a CB change. When the headroom is
# smaller, or the catalog has a runtime of a newer minor line than latest, the next NEW_RUNTIME_COUNT patch versions
# after that newest runtime (and every catalog runtime newer than latest, if it is not supported yet) are added to
# cb.runtimes.supported and cb.runtimes.latest is set to the last of them, in place.
#
# Environment: CONFIG_FILE, CATALOG_URL, MIN_HEADROOM, NEW_RUNTIME_COUNT.
# Outputs (GITHUB_OUTPUT), only when CONFIG_FILE was changed: has_changes, latest, newest, first_date, added, new_latest.
set -euo pipefail

# Prints the quoted value of KEY inside the cb.runtimes block.
read_key() {
  awk -v key="$1" '/^  runtimes:/ { in_block = 1; next }
                   in_block && /^  [^ ]/ { exit }
                   in_block && $0 ~ "^    " key ":" && match($0, /"[^"]*"/) {
                     print substr($0, RSTART + 1, RLENGTH - 2); exit }' "$CONFIG_FILE"
}

# Replaces the quoted value of KEY inside the cb.runtimes block.
write_key() {
  awk -v key="$1" -v value="$2" '/^  runtimes:/ { in_block = 1 }
                                 in_block && /^  [^ ]/ && !/^  runtimes:/ { in_block = 0 }
                                 in_block && $0 ~ "^    " key ":" { sub(/"[^"]*"/, "\"" value "\"") }
                                 { print }' "$CONFIG_FILE" > "$CONFIG_FILE.tmp"
  mv "$CONFIG_FILE.tmp" "$CONFIG_FILE"
}

# Exit status 0 when version $1 is newer than version $2.
newer() {
  [ "$1" != "$2" ] && [ "$(printf '%s\n%s\n' "$1" "$2" | sort -V | tail -1)" = "$1" ]
}

latest=$(read_key latest)
supported=$(read_key supported)
if [ -z "${latest}" ] || [ -z "${supported}" ]; then
  echo "ERROR: could not read cb.runtimes.latest and cb.runtimes.supported from ${CONFIG_FILE}" >&2
  exit 1
fi
echo "cb.runtimes.latest on master: ${latest}"

catalog="${RUNNER_TEMP:-/tmp}/catalog.json"
curl -sSL --fail --retry 3 -o "$catalog" "$CATALOG_URL"
versions=$(jq -r '.images["cdh-images"][]["stack-details"].version' "$catalog" \
             | grep -E '^[0-9]+\.[0-9]+\.[0-9]+$' | sort -uV || true)
newest=$(tail -1 <<< "$versions")
if [ -z "${newest}" ]; then
  echo "ERROR: no runtime found in ${CATALOG_URL}" >&2
  exit 1
fi
echo "newest runtime in the image catalog: ${newest}"

line="${newest%.*}"
patch="${newest##*.}"
if [ "${latest%.*}" = "$line" ]; then
  headroom=$(( ${latest##*.} - patch ))
  echo "headroom: ${headroom}, minimum: ${MIN_HEADROOM}"
  if [ "$headroom" -ge "$MIN_HEADROOM" ]; then
    exit 0
  fi
elif newer "${latest%.*}" "$line"; then
  echo "latest is on a newer minor line than any runtime in the image catalog, nothing to do."
  exit 0
else
  echo "the image catalog has a runtime of a newer minor line than latest"
fi

candidates=$(seq $((patch + 1)) $((patch + NEW_RUNTIME_COUNT)) | sed "s/^/${line}./")
missing=$(while read -r v; do if newer "$v" "$latest"; then echo "$v"; fi; done <<< "$versions")
candidates=$(printf '%s\n%s\n' "$missing" "$candidates" | sed '/^$/d')
added=$(grep -vxF -f <(tr ',' '\n' <<< "$supported") <<< "$candidates" | paste -sd, - || true)
new_latest="${line}.$((patch + NEW_RUNTIME_COUNT))"
echo "setting latest to ${new_latest}, adding to supported: ${added:-nothing}"
expected_supported="${supported}${added:+,${added}}"
write_key supported "$expected_supported"
write_key latest "$new_latest"
if [ "$(read_key supported)" != "$expected_supported" ] || [ "$(read_key latest)" != "$new_latest" ]; then
  echo "ERROR: failed to update supported/latest in ${CONFIG_FILE}" >&2
  exit 1
fi
git diff -- "$CONFIG_FILE"

first_date=$(jq -r --arg v "$newest" '[.images["cdh-images"][] | select(.["stack-details"].version == $v) | .date] | min' "$catalog")
{
  echo "has_changes=true"
  echo "latest=${latest}"
  echo "newest=${newest}"
  echo "first_date=${first_date}"
  echo "added=${added}"
  echo "new_latest=${new_latest}"
} >> "$GITHUB_OUTPUT"
