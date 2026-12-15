#!/usr/bin/env bash

set -e
set -o pipefail

CSD_DIR=/opt/cloudera/csd
LOG_FILE=/var/log/csd_downloader.log

{%- if salt['pillar.get']('proxy:host') %}
proxy="{{ pillar['proxy']['protocol'] }}://{{ pillar['proxy']['host'] }}:{{ pillar['proxy']['port'] }}"
PROXY_ARGS=(-x "$proxy")
{%- else %}
PROXY_ARGS=()
{%- endif %}

{%- if salt['pillar.get']('proxy:password') %}
proxy_auth="{{ pillar['proxy']['user'] }}:{{ pillar['proxy']['password'] }}"
PROXY_AUTH_ARGS=(--proxy-user "$proxy_auth")
{%- else %}
PROXY_AUTH_ARGS=()
{%- endif %}

{% if salt['pillar.get']('cloudera-manager:csd-urls') %}
csdUrls=({%- for url in salt['pillar.get']('cloudera-manager:csd-urls') -%}
{{ url + " " }}
{%- endfor %})

{%- if salt['pillar.get']('cloudera-manager:paywall_username') %}
CREDENTIAL="{{ salt['pillar.get']('cloudera-manager:paywall_username') }}:{{ salt['pillar.get']('cloudera-manager:paywall_password') }}"
echo "$(date '+%d/%m/%Y %H:%M:%S') - Paywall credential found " |& tee -a "$LOG_FILE"
{%- endif %}

# A complete jar ends with the zip "end of central directory" record: 22 bytes plus a comment of up to 65535 bytes
ZIP_EOCD_MAX_DISTANCE=65558
# Cloudera Manager opens a CSD with java.util.jar.JarFile, which needs that record. A truncated download does not have it.
isCompleteJar() {
  [ -s "$1" ] && LC_ALL=C grep -qa $'PK\x05\x06' < <(tail -c "$ZIP_EOCD_MAX_DISTANCE" "$1")
}

mkdir -p "$CSD_DIR"
cd "$CSD_DIR"
# Download next to the CSD directory first, so that a failed or partial download never shows up there as a CSD
downloadDir="$(mktemp -d "${CSD_DIR}.download.XXXXXX")"
trap 'rm -rf "$downloadDir"' EXIT
declare -a desiredFiles=()
declare -a failedUrls=()

for url in "${csdUrls[@]}"
do
  fileName=$(basename "$url")
  echo "$(date '+%d/%m/%Y %H:%M:%S') - Trying to download CSD file name ($fileName) from URL: ($url) " |& tee -a "$LOG_FILE"
  desiredFiles+=("$fileName")
  if isCompleteJar "$fileName"
  then
    echo "$(date '+%d/%m/%Y %H:%M:%S') - ($fileName) already exists " |& tee -a "$LOG_FILE"
  else
    if [ -e "$fileName" ]
    then
      echo "$(date '+%d/%m/%Y %H:%M:%S') - ($fileName) exists but it is not a complete jar file, downloading it again " |& tee -a "$LOG_FILE"
    fi
    AUTH_ARGS=()
    if [[ $url == *"archive.cloudera.com"* ]] && [ -n "${CREDENTIAL:-}" ];
    then
      AUTH_ARGS=(-u "$CREDENTIAL")
      echo "$(date '+%d/%m/%Y %H:%M:%S') - Adding paywall credential for authentication header ($url) " |& tee -a "$LOG_FILE"
    else
      echo "$(date '+%d/%m/%Y %H:%M:%S') - Paywall credential is not necessary to access CSD ($url) " |& tee -a "$LOG_FILE"
    fi
    echo "$(date '+%d/%m/%Y %H:%M:%S') - Downloading ($url) " |& tee -a "$LOG_FILE"
    if curl -L -R --fail "${PROXY_ARGS[@]}" "${PROXY_AUTH_ARGS[@]}" "${AUTH_ARGS[@]}" -o "$downloadDir/$fileName" "$url" |& tee -a "$LOG_FILE" \
        && isCompleteJar "$downloadDir/$fileName"
    then
      mv -f "$downloadDir/$fileName" "$fileName"
    else
      echo "$(date '+%d/%m/%Y %H:%M:%S') - Failed to download a complete CSD file from ($url) " |& tee -a "$LOG_FILE"
      rm -f "$downloadDir/$fileName"
      failedUrls+=("$url")
    fi
  fi
done

if [ -n "${failedUrls[*]}" ]
then
  echo "$(date '+%d/%m/%Y %H:%M:%S') - Failed to download CSD files from: ${failedUrls[*]} . No CSD file was removed. " |& tee -a "$LOG_FILE" >&2
  exit 1
fi

{% if not salt['pillar.get']('cloudera-manager:upgrade-preparation') %}
declare -A desiredMap
for f in "${desiredFiles[@]}"; do
  desiredMap["$f"]=1
done

for file in *; do
  [[ -f "$file" ]] || continue

  if [[ -z "${desiredMap[$file]}" ]]; then
    echo "$(date '+%d/%m/%Y %H:%M:%S') - Removing obsolete CSD: $file" |& tee -a "$LOG_FILE"
    rm -f "$file"
  fi
done
{%- endif %}

{% else %}
echo "$(date '+%d/%m/%Y %H:%M:%S') - No CSDs to download. " |& tee -a "$LOG_FILE"

{% endif %}
