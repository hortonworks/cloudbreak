#!/usr/bin/env bash
set -euo pipefail

# ---------------------------------------------------------------------------
# freeipa_remove_keepalive_entries.sh
#
# Deletes the replication keep-alive entries ("cn=repl keep alive <rid>,<suffix>")
# of the FreeIPA servers that are being removed, once and from one surviving
# server, before 'ipa server-del' runs for them.  Then it waits until this server
# has applied the delete.
#
# Why: after 'ipa server-del' the topology plugin starts a CleanAllRUV task on
# every master, and each of them deletes the removed replica's keep-alive entry.
# Deletes of the same entry issued on two servers at about the same time get two
# CSNs, which 389-ds can replay to each other forever.  When the entry is already
# gone, the tasks log "No Keep-Alive entry to remove" and delete nothing, so only
# the one delete issued here exists.
#
# The same state runs on every surviving server:
#   1. Read the local replica RUVs and take every replica ID that a removed host
#      owns, per suffix (the domain suffix and o=ipaca; the IDs differ per
#      suffix, and one host can own several).
#   2. Only the server named in DELETER deletes those entries.  "No such object"
#      (32) counts as deleted.
#   3. Every server, the deleter too, polls its local directory until none of the
#      entries exists any more.  Only local reads are made.
#
# Exit codes: 0 when the entries are gone here, also when no removed host has a
# replica ID in the local RUVs; 2 when entries are still present here after
# TIMEOUT_SECONDS ("TIMEOUT after" on stderr names them); 1 on a usage error.
#
# Deadlines.  No delete is started at or after the delete deadline, and a delete
# is cut short (and killed 5s later) at it: once the caller stops waiting the
# downscale goes on to 'ipa server-del', and a delete still sent after that
# would race the CleanAllRUV deletes, which is the loop this script prevents.
# The delete deadline is
# TIMEOUT_SECONDS after the start, or DELETE_CUTOFF_EPOCH when that comes first:
# the caller sets it from its own clock when it plans the cleanup and keeps it when
# the job is run again (a restarted flow), so a script that starts late (a slow
# minion, a rerun) cannot move the deadline past the time the caller waits for, and
# the caller waits until then also when it lost track of the job.
# Sleeps never go past the deadlines either.  A read is cut
# short at LDAP_OP_TIMEOUT_SECONDS and at TIMEOUT_SECONDS +
# LDAP_OP_TIMEOUT_SECONDS, so the script ends by TIMEOUT_SECONDS +
# LDAP_OP_TIMEOUT_SECONDS + 5 seconds.  KeepAliveEntryCleanupService waits
# longer than that.
#
# Required env vars:
#   REALM                  – the realm; the local server is bound over the LDAPI
#                            socket of its instance as root (SASL EXTERNAL, which
#                            389-ds maps to Directory Manager)
#   REMOVED_HOSTS          – comma-separated FQDNs of the removed hosts (empty →
#                            exit 0)
#   DELETER                – FQDN of the one surviving server that deletes
#
# Optional env vars (with defaults):
#   TIMEOUT_SECONDS        (default: 90)
#   POLL_INTERVAL_SECONDS  (default: 1)
#   LDAP_OP_TIMEOUT_SECONDS (default: 10)
#   DELETE_CUTOFF_EPOCH    (default: none) – epoch seconds after which no delete
#                            is started
# ---------------------------------------------------------------------------

# removed_host_ruv_elements (the RUV parsing shared with freeipa_check_replication_cleanup.sh).
# shellcheck source=freeipa_replication_lib.sh
source "$(dirname "${BASH_SOURCE[0]}")/freeipa_replication_lib.sh"

: "${REALM:?REALM is required}"
REMOVED_HOSTS="${REMOVED_HOSTS:-}"
DELETER="${DELETER:-}"
TIMEOUT_SECONDS="${TIMEOUT_SECONDS:-90}"
POLL_INTERVAL_SECONDS="${POLL_INTERVAL_SECONDS:-1}"
LDAP_OP_TIMEOUT_SECONDS="${LDAP_OP_TIMEOUT_SECONDS:-10}"
DELETE_CUTOFF_EPOCH="${DELETE_CUTOFF_EPOCH:-}"

for setting in TIMEOUT_SECONDS POLL_INTERVAL_SECONDS LDAP_OP_TIMEOUT_SECONDS; do
  if [[ ! "${!setting}" =~ ^[0-9]+$ ]] || (( ${!setting} < 1 )); then
    echo "${setting} must be a positive integer, got '${!setting}'" >&2
    exit 1
  fi
done
if [[ -n "$DELETE_CUTOFF_EPOCH" && ! "$DELETE_CUTOFF_EPOCH" =~ ^[0-9]+$ ]]; then
  echo "DELETE_CUTOFF_EPOCH must be epoch seconds, got '${DELETE_CUTOFF_EPOCH}'" >&2
  exit 1
fi

if [[ -z "$REMOVED_HOSTS" ]]; then
  echo "REMOVED_HOSTS is empty — no keep-alive entry to remove, exiting successfully."
  exit 0
fi
if [[ -z "$DELETER" ]]; then
  echo "DELETER is required: the FQDN of the surviving server that deletes the keep-alive entries" >&2
  exit 1
fi

if ! LOCAL_FQDN="$(hostname -f)" || [[ -z "$LOCAL_FQDN" ]]; then
  echo "Cannot determine the FQDN of this host ('hostname -f' failed); not removing the keep-alive entries of '${REMOVED_HOSTS}'" >&2
  exit 1
fi
LDAP_BIND=(-H "ldapi://%2Frun%2Fslapd-${REALM//./-}.socket" -Q -Y EXTERNAL)
echo "Removing the keep-alive entries of '${REMOVED_HOSTS}' on ${LOCAL_FQDN}; deleting server: ${DELETER}"

start_time="$(date +%s)"
HARD_DEADLINE_SECONDS=$(( TIMEOUT_SECONDS + LDAP_OP_TIMEOUT_SECONDS ))
DELETE_DEADLINE_SECONDS="$TIMEOUT_SECONDS"
if [[ -n "$DELETE_CUTOFF_EPOCH" ]] && (( DELETE_CUTOFF_EPOCH - start_time < DELETE_DEADLINE_SECONDS )); then
  DELETE_DEADLINE_SECONDS=$(( DELETE_CUTOFF_EPOCH - start_time ))
  echo "The delete cutoff (epoch ${DELETE_CUTOFF_EPOCH}) is ${DELETE_DEADLINE_SECONDS}s after the start; no delete is started after it"
fi
update_elapsed() {
  elapsed=$(( $(date +%s) - start_time ))
}

# Set op_timeout to the seconds an LDAP call may take: LDAP_OP_TIMEOUT_SECONDS,
# but no later than the deadline (seconds since the start) given as the argument.
# Returns non-zero when no second is left, and then the call must be skipped
# ('timeout 0' would not limit it at all).
set_op_timeout() {
  update_elapsed
  op_timeout=$(( $1 - elapsed ))
  if (( op_timeout > LDAP_OP_TIMEOUT_SECONDS )); then
    op_timeout="$LDAP_OP_TIMEOUT_SECONDS"
  fi
  (( op_timeout >= 1 ))
}

# The DNs of the keep-alive entries of the removed hosts, from the local RUVs.
# Sets keepalive_dns; returns non-zero when the RUVs could not be read completely.
read_keepalive_dns() {
  local ldif records kind suffix rid host rc=0
  if ! set_op_timeout "$HARD_DEADLINE_SECONDS"; then
    echo "Not reading the replica RUVs: the hard deadline is reached"
    return 1
  fi
  ldif="$(timeout -k 5 "$op_timeout" ldapsearch -LLL -o ldif-wrap=no "${LDAP_BIND[@]}" \
    -b "cn=mapping tree,cn=config" "(objectclass=nsds5replica)" nsDS5ReplicaRoot nsds50ruv 2>&1)" || rc=$?
  if [[ "$rc" -ne 0 ]]; then
    echo "Reading the replica RUVs failed with exit code ${rc}"
    if [[ -n "$ldif" ]]; then
      head -n 2 <<< "$ldif" | sed 's/^/  /'
    fi
    return 1
  fi
  # Checked explicitly: this function runs in a condition, where set -e does not apply.
  if ! records="$(removed_host_ruv_elements "$REMOVED_HOSTS" <<< "$ldif")"; then
    echo "Parsing the replica RUVs failed"
    return 1
  fi
  keepalive_dns=()
  while IFS=$'\x1f' read -r kind suffix rid host; do
    case "$kind" in
      LEFTOVER)
        echo "RUV of '${suffix}' lists removed host ${host} as replica ID ${rid}"
        keepalive_dns+=("cn=repl keep alive ${rid},${suffix}")
        ;;
      UNREADABLE)
        echo "The replica RUVs could not be read completely"
        return 1
        ;;
    esac
  done <<< "$records"
}

# Delete one keep-alive entry.  Returns non-zero unless the entry is gone (0 or 32).
delete_keepalive_entry() {
  local dn="$1" out rc=0
  if ! set_op_timeout "$DELETE_DEADLINE_SECONDS"; then
    echo "Not deleting '${dn}': the delete deadline is reached"
    return 1
  fi
  out="$(timeout -k 5 "$op_timeout" ldapdelete "${LDAP_BIND[@]}" "$dn" 2>&1)" || rc=$?
  echo "ldapdelete '${dn}' returned ${rc}"
  if [[ "$rc" -ne 0 && "$rc" -ne 32 && -n "$out" ]]; then
    head -n 2 <<< "$out" | sed 's/^/  /'
  fi
  [[ "$rc" -eq 0 || "$rc" -eq 32 ]]
}

# Sleep POLL_INTERVAL_SECONDS, but not past TIMEOUT_SECONDS (at least 1s).
poll_sleep() {
  local remaining
  update_elapsed
  remaining=$(( TIMEOUT_SECONDS - elapsed ))
  if (( remaining > POLL_INTERVAL_SECONDS )); then
    remaining="$POLL_INTERVAL_SECONDS"
  elif (( remaining < 1 )); then
    remaining=1
  fi
  sleep "$remaining"
}

# Returns 0 when the entry no longer exists here.  A failed read counts as present.
# Keep-alive entries are ldapsubentry entries, which a search only returns when the filter asks for them.
keepalive_entry_gone() {
  local dn="$1" out rc=0
  if ! set_op_timeout "$HARD_DEADLINE_SECONDS"; then
    echo "Not reading '${dn}': the hard deadline is reached"
    return 1
  fi
  out="$(timeout -k 5 "$op_timeout" ldapsearch -LLL -o ldif-wrap=no "${LDAP_BIND[@]}" \
    -s base -b "$dn" "(objectclass=ldapsubentry)" dn 2>&1)" || rc=$?
  if [[ "$rc" -eq 32 ]]; then
    return 0
  elif [[ "$rc" -ne 0 ]]; then
    echo "Reading '${dn}' failed with exit code ${rc}"
    return 1
  fi
  ! grep -qi "^dn:" <<< "$out"
}

keepalive_dns=()
while ! read_keepalive_dns; do
  update_elapsed
  if (( elapsed >= TIMEOUT_SECONDS )); then
    echo "TIMEOUT after ${elapsed}s: the replica RUVs on ${LOCAL_FQDN} could not be read, no keep-alive entry of '${REMOVED_HOSTS}' was removed" >&2
    exit 2
  fi
  poll_sleep
done

if [[ ${#keepalive_dns[@]} -eq 0 ]]; then
  echo "No replica ID of '${REMOVED_HOSTS}' is listed in the RUVs on ${LOCAL_FQDN}; no keep-alive entry to remove."
  exit 0
fi

is_deleter=""
if [[ "${LOCAL_FQDN,,}" == "${DELETER,,}" ]]; then
  is_deleter=1
fi

# A delete that failed is retried on the next poll while the entry is still here.  That adds no second
# delete CSN: once a delete was applied, the next one returns 32.
declare -A deleted=()
while true; do
  pending=()
  for dn in "${keepalive_dns[@]}"; do
    if keepalive_entry_gone "$dn"; then
      continue
    fi
    if [[ -n "$is_deleter" && -z "${deleted[$dn]:-}" ]] && delete_keepalive_entry "$dn"; then
      deleted[$dn]=1
      if keepalive_entry_gone "$dn"; then
        continue
      fi
    fi
    pending+=("$dn")
  done

  update_elapsed
  if [[ ${#pending[@]} -eq 0 ]]; then
    echo "SUCCESS: the keep-alive entries of '${REMOVED_HOSTS}' are gone on ${LOCAL_FQDN} after ${elapsed}s: ${keepalive_dns[*]}"
    exit 0
  fi
  if (( elapsed >= TIMEOUT_SECONDS )); then
    {
      echo "TIMEOUT after ${elapsed}s waiting for the keep-alive entries of '${REMOVED_HOSTS}' to be removed on ${LOCAL_FQDN} (deleting server: ${DELETER})."
      echo "Still present on ${LOCAL_FQDN}:"
      printf '  %s\n' "${pending[@]}"
    } >&2
    exit 2
  fi
  echo "Waiting for the keep-alive entries to be removed on ${LOCAL_FQDN} (elapsed ${elapsed}s / ${TIMEOUT_SECONDS}s): ${pending[*]}"
  poll_sleep
done
