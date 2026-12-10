#!/usr/bin/env bash
# Sourced by the embedded DB certificate rotation scripts; expects PGSQL_PRINCIPAL to be set by the caller.
# The cert_* functions take the output of 'ipa cert-show' as their argument.

# Exit code of ipa_cert_show for a certificate that is not in FreeIPA. Newer FreeIPA servers (4.13) exit with 2 (object not found),
# older ones (4.9) report a missing certificate as a failed CA request (404) with exit code 1, which is told apart by its message.
# Any other error (Kerberos, network, ...) keeps ipa's exit code 1.
IPA_EXIT_NOT_FOUND=2

# Prints the output of 'ipa cert-show' for the given serial number, passes ipa's stderr through and returns the exit code of ipa
# (IPA_EXIT_NOT_FOUND if the certificate is missing), so the caller can tell a certificate that is not in FreeIPA from a failed read:
# rc=0; out=$(ipa_cert_show "$sn") || rc=$?
function ipa_cert_show() {
  local rc=0 err_file
  err_file=$(mktemp)
  ipa cert-show "$1" 2> "${err_file}" || rc=$?
  cat "${err_file}" >&2
  if [ "${rc}" -ne 0 ] && grep -qE 'Certificate ID [^ ]+ not found' "${err_file}"; then
    rc=${IPA_EXIT_NOT_FOUND}
  fi
  rm -f "${err_file}"
  return "${rc}"
}

function cert_owned_by_postgres() {
  grep -qF "Owner service: ${PGSQL_PRINCIPAL}@" <<< "$1"
}

# A missing or unparsable 'Not After:' date is treated as not expired.
function cert_is_expired() {
  local not_after not_after_epoch
  not_after=$(grep -m1 "Not After:" <<< "$1" | cut -f2- -d: | xargs || true)
  [ -n "${not_after}" ] || return 1
  not_after_epoch=$(date -d "${not_after}" +%s 2>/dev/null) || return 1
  [ "${not_after_epoch}" -lt "$(date +%s)" ]
}

function cert_is_valid_postgres_cert() {
  cert_owned_by_postgres "$1" && grep -q "Revoked: False" <<< "$1" && ! cert_is_expired "$1"
}

# Prints, on one line, the serial numbers of the valid (not revoked, not expired) certificates owned by PGSQL_PRINCIPAL found by ipa cert-find.
# Certificates missing from FreeIPA are skipped silently, certificates of other principals and unreadable ones are only reported as warnings on stderr.
function get_non_revoked_serial_numbers_array() {
  local non_revoked_serial_numbers=()
  local not_owned_count=0
  local unreadable_count=0
  local unreadable_serial_numbers=""
  local serial_numbers sn cert_show rc

  serial_numbers=$(ipa cert-find --services=${PGSQL_PRINCIPAL} | grep "Serial number: " | cut -f2- -d: | xargs || true)

  for sn in ${serial_numbers}; do
    rc=0
    cert_show=$(ipa_cert_show "$sn") || rc=$?
    if [ "${rc}" -eq "${IPA_EXIT_NOT_FOUND}" ]; then
      continue
    elif [ "${rc}" -ne 0 ]; then
      unreadable_count=$((unreadable_count + 1))
      unreadable_serial_numbers="${unreadable_serial_numbers} $sn"
    elif cert_is_valid_postgres_cert "${cert_show}"; then
      non_revoked_serial_numbers+=("$sn")
    elif ! cert_owned_by_postgres "${cert_show}"; then
      not_owned_count=$((not_owned_count + 1))
    fi
  done

  if [ "${not_owned_count}" -gt 0 ]; then
    echo "$(date '+%d/%m/%Y %H:%M:%S') - WARNING: ipa cert-find returned ${not_owned_count} certificate(s) not owned by ${PGSQL_PRINCIPAL}, ignoring them." >&2
  fi
  if [ "${unreadable_count}" -gt 0 ]; then
    echo "$(date '+%d/%m/%Y %H:%M:%S') - WARNING: could not read ${unreadable_count} certificate(s) returned by ipa cert-find:${unreadable_serial_numbers}" >&2
  fi

  echo "${non_revoked_serial_numbers[@]+"${non_revoked_serial_numbers[@]}"}"
}

# Revokes the serials listed in the given file one by one, skipping certificates that are not owned by postgres,
# already revoked or already expired. Certificates missing from FreeIPA are skipped, any other read failure fails the function.
function revoke_postgres_owned_certs() {
  local sn cert_show rc
  while IFS= read -r sn || [ -n "$sn" ]; do
    sn="${sn//[[:space:]]/}"
    [ -z "$sn" ] && continue
    rc=0
    cert_show=$(ipa_cert_show "$sn") || rc=$?
    if [ "${rc}" -eq "${IPA_EXIT_NOT_FOUND}" ]; then
      echo "$(date '+%d/%m/%Y %H:%M:%S') - Skipping cert with serial number: $sn, not found in FreeIPA"
      continue
    elif [ "${rc}" -ne 0 ]; then
      echo "$(date '+%d/%m/%Y %H:%M:%S') - Failed to read cert with serial number: $sn (ipa exit code: ${rc})"
      return 1
    fi
    if ! cert_owned_by_postgres "${cert_show}"; then
      echo "$(date '+%d/%m/%Y %H:%M:%S') - Skipping cert with serial number: $sn, not owned by ${PGSQL_PRINCIPAL}"
      continue
    fi
    if grep -q "Revoked: True" <<< "${cert_show}"; then
      echo "$(date '+%d/%m/%Y %H:%M:%S') - Cert with serial number: $sn is already revoked"
      continue
    fi
    if cert_is_expired "${cert_show}"; then
      echo "$(date '+%d/%m/%Y %H:%M:%S') - Cert with serial number: $sn is already expired, revocation is not necessary"
      continue
    fi
    echo "$(date '+%d/%m/%Y %H:%M:%S') - Revoking cert with serial number: $sn"
    ipa cert-revoke "$sn"
  done < "$1"
}
