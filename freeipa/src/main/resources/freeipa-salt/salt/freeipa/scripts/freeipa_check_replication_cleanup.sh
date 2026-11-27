#!/usr/bin/env bash
set -euo pipefail

# ---------------------------------------------------------------------------
# freeipa_check_replication_cleanup.sh
#
# Cleans up 389-ds replication for a set of removed hosts and confirms
# convergence.  On each poll it actively deletes any replication agreement that
# still points at a removed host (over LDAP as Directory Manager), then checks
# that no such agreements remain, no CleanAllRUV task is still in flight and no
# replica RUV still lists a removed host.
# Exits 0 on convergence; fails fast with an actionable message on timeout.
#
# Deleting the agreement is safe: TARGET_HOSTS are hosts being removed (already
# uninstalled), so their agreements are dangling by definition.  This is
# necessary because 'ipa server-del' removes the topology-plugin-managed
# "<a>-to-<b>" segment agreements but leaves legacy "meTo<host>" agreements
# behind — and nothing else deletes them, so they otherwise block a re-join or
# downscale until timeout.
#
# The RUV check: the forced CleanAllRUV run by 'ipa server-del' sometimes leaves
# the removed host's replica ID in this server's RUV although the changelog was
# already purged of it.  Outbound replication of that suffix then fails for good
# ("Can't locate CSN").  The rules:
#   - An RUV element that names a removed host is pending.
#   - While a clean runs on this server, only wait.  A clean runs while there is
#     a task entry here, or a nsds5ReplicaCleanRUV / nsds5ReplicaAbortCleanRUV
#     value in a replica entry (all a clean propagated from a peer leaves here).
#   - A failed or incomplete read is pending, and nothing is issued from it.
#   - When elements stay, nothing ran here for RUV_RECLEAN_SETTLE_SECONDS and
#     at least RUV_RECLEAN_GRACE_SECONDS passed since the start (the clean
#     propagated from a peer can take minutes to arrive), CleanAllRUV is issued
#     again for each of them under a new task name.  This is done at most
#     RUV_RECLEAN_MAX_ROUNDS times, and never in the last minute before the
#     timeout, so the result can still be seen.  The new name matters:
#     'ipa-replica-manage clean-dangling-ruv' reuses the finished 'clean <rid>'
#     task, which 389-ds keeps for about an hour, and so cleans nothing.
#   Every surviving master runs this check at the same time, so each adds a
#   stagger of 0, 1 or 2 poll intervals, from its host name, to the grace.  The
#   first master's clean then usually reaches the others as a clean value before
#   they issue their own.
#
# Time is wall-clock time since the start.  The check times out in the first
# poll that starts at or after TIMEOUT_SECONDS and still finds something
# pending.  Every LDAP call is cut short at TIMEOUT_SECONDS + 60s, so the script
# ends well inside the caller's budget (TIMEOUT_SECONDS + 120s).
#
# Required env vars:
#   FPW              – 389-ds Directory Manager password
#   TARGET_HOSTS     – comma-separated FQDNs of removed hosts (empty → exit 0)
#
# Optional env vars (with defaults):
#   LDAP_URI                    (default: ldap://localhost)
#   REALM                       (default: none) – with it, the local server
#                               (ldap://localhost) is bound over the LDAPI socket
#                               of its instance as root instead of with FPW
#   TIMEOUT_SECONDS             (default: 600)
#   POLL_INTERVAL_SECONDS       (default: 10)
#   CHECK_RUV                   (default: true) – "false" does not count RUV
#                               elements of the removed hosts (and so re-issues
#                               nothing), for the pre-join call, when this
#                               host's own old replica ID may still be listed;
#                               cleans running there, of any replica ID, still
#                               count
#   RUV_RECLEAN_GRACE_SECONDS   (default: 300)
#   RUV_RECLEAN_SETTLE_SECONDS  (default: 30)
#   RUV_RECLEAN_MAX_ROUNDS      (default: 3) – every round counts, also one
#                               whose add failed
#   RUV_RECLEAN_STAGGER_SECONDS (default: 0, 1 or 2 poll intervals from a hash
#                               of the host name)
#   LDAP_OP_TIMEOUT_SECONDS     (default: 30)
# ---------------------------------------------------------------------------

LDAP_URI="${LDAP_URI:-ldap://localhost}"
REALM="${REALM:-}"
: "${FPW:?FPW (Directory Manager password) is required}"
TARGET_HOSTS="${TARGET_HOSTS:-}"
TIMEOUT_SECONDS="${TIMEOUT_SECONDS:-600}"
POLL_INTERVAL_SECONDS="${POLL_INTERVAL_SECONDS:-10}"
CHECK_RUV="${CHECK_RUV:-true}"
RUV_RECLEAN_GRACE_SECONDS="${RUV_RECLEAN_GRACE_SECONDS:-300}"
RUV_RECLEAN_SETTLE_SECONDS="${RUV_RECLEAN_SETTLE_SECONDS:-30}"
RUV_RECLEAN_MAX_ROUNDS="${RUV_RECLEAN_MAX_ROUNDS:-3}"
RUV_RECLEAN_STAGGER_SECONDS="${RUV_RECLEAN_STAGGER_SECONDS:-$(( $(printf '%s' "${HOSTNAME:-}" | cksum | cut -d' ' -f1) % 3 * POLL_INTERVAL_SECONDS ))}"
LDAP_OP_TIMEOUT_SECONDS="${LDAP_OP_TIMEOUT_SECONDS:-30}"
HARD_DEADLINE_SECONDS=$(( TIMEOUT_SECONDS + 60 ))

if [[ -z "$TARGET_HOSTS" ]]; then
  echo "TARGET_HOSTS is empty — nothing to check, exiting successfully."
  exit 0
fi

# How to bind.  The local server is reached over the LDAPI socket of its instance
# (named after the realm) as root, with SASL EXTERNAL, which 389-ds maps to Directory
# Manager: FreeIPA can require secure binds (nsslapd-require-secure-binds, set when the
# LDAP agent uses TLS), which refuses a simple bind over ldap://localhost.  A remote
# server (the pre-join call, over ldaps://) is bound as Directory Manager with FPW.
if [[ "$LDAP_URI" == "ldap://localhost" && -n "$REALM" ]]; then
  ldapi_uri="ldapi://%2Frun%2Fslapd-${REALM//./-}.socket"
  LDAP_BIND=(-H "$ldapi_uri" -Q -Y EXTERNAL)
  LDAP_BIND_HINT="-H '${ldapi_uri}' -Q -Y EXTERNAL"
  echo "Binding to ${ldapi_uri} as root (SASL EXTERNAL)"
else
  LDAP_BIND=(-H "$LDAP_URI" -x -D "cn=Directory Manager" -w "$FPW")
  LDAP_BIND_HINT="-x -H ${LDAP_URI} -D 'cn=Directory Manager' -w '<password>'"
  echo "Binding to ${LDAP_URI} as cn=Directory Manager"
fi

# The time helpers set variables rather than print, which saves two processes
# per LDAP call.
start_time="$(date +%s)"
update_elapsed() {
  elapsed=$(( $(date +%s) - start_time ))
}

# Set op_timeout to the seconds an LDAP call may take: LDAP_OP_TIMEOUT_SECONDS,
# but so that the call, with the 5 seconds 'timeout -k 5' may add to kill it,
# ends by the hard deadline.  Returns non-zero when no second is left, and then
# the call is skipped ('timeout 0' would not limit it at all).
set_op_timeout() {
  update_elapsed
  op_timeout=$(( HARD_DEADLINE_SECONDS - 5 - elapsed ))
  if (( op_timeout > LDAP_OP_TIMEOUT_SECONDS )); then
    op_timeout="$LDAP_OP_TIMEOUT_SECONDS"
  fi
  (( op_timeout >= 1 ))
}

# Run an ldapsearch and print its output (stdout+stderr).  Returns non-zero when
# the search failed or timed out (exit code 124), so a caller never takes a
# failed read for an empty one; the exit code is logged.  "No such object" (32)
# is an empty result: a task container may not exist yet.
# Args: <scope> <base> <filter> [attrs...]  where scope is base|one|sub.
ldapq() {
  local scope="$1" base="$2" filter="$3" rc=0 out
  shift 3
  if ! set_op_timeout; then
    echo "ldapsearch under '${base}' skipped: the hard deadline is reached" >&2
    return 1
  fi
  out="$(timeout -k 5 "$op_timeout" ldapsearch -o ldif-wrap=no -LLL \
    "${LDAP_BIND[@]}" \
    -b "$base" \
    -s "$scope" \
    "$filter" "$@" 2>&1)" || rc=$?
  if [[ "$rc" -ne 0 && "$rc" -ne 32 ]]; then
    # Exit code 255 alone does not tell a refused connection from a bad certificate.
    echo "ldapsearch under '${base}' failed with exit code ${rc}" >&2
    if [[ -n "$out" ]]; then
      head -n 2 <<< "$out" | sed 's/^/  /' >&2
    fi
    return 1
  fi
  printf '%s\n' "$out"
}

# Build an LDAP filter for replication agreements that mention any of the
# removed hosts.  Input: comma-separated list in $TARGET_HOSTS.
build_host_filter() {
  local _host parts=()

  IFS=',' read -ra _hosts <<< "$TARGET_HOSTS"

  for _host in "${_hosts[@]}"; do
    _host="${_host# }"   # trim leading space
    _host="${_host% }"   # trim trailing space
    [[ -n "$_host" ]] && parts+=("(nsDS5ReplicaHost=${_host})")
  done

  if [[ ${#parts[@]} -eq 0 ]]; then
    echo "(objectclass=nsds5replicationagreement)"
    return
  fi

  if [[ ${#parts[@]} -eq 1 ]]; then
    echo "(&(objectclass=nsds5replicationagreement)${parts[0]})"
    return
  fi

  local p or_clause="(|"
  for p in "${parts[@]}"; do
    or_clause+="$p"
  done
  or_clause+=")"
  echo "(&(objectclass=nsds5replicationagreement)${or_clause})"
}

HOST_FILTER="$(build_host_filter)"

# Delete any replication agreements still pointing at the removed hosts.  These
# entries live in the local cn=config of the queried server (they are not
# replicated), so the delete takes effect immediately and is what unblocks
# convergence — nothing else removes legacy "meTo<host>" agreements.  Idempotent
# and tolerant of already-absent entries.  A failed search deletes nothing; the
# agreement check below reports it.
delete_lingering_agreements() {
  local ldif dn
  ldif="$(ldapq sub "cn=mapping tree,cn=config" "$HOST_FILTER" dn)" || return 0
  while IFS= read -r dn; do
    if [[ -z "$dn" ]]; then
      continue
    fi
    if ! set_op_timeout; then
      echo "Not removing '${dn}': the hard deadline is reached"
      break
    fi
    echo "Removing lingering replication agreement for removed host: ${dn}"
    if ! timeout -k 5 "$op_timeout" ldapdelete "${LDAP_BIND[@]}" "$dn" 2>&1; then
      echo "  delete returned non-zero for '${dn}' (may already be gone or recreated); will re-check on next poll"
    fi
  done <<< "$(sed -n 's/^dn: //p' <<< "$ldif")"
}

# Read the replica entries (on stdin) and print one \x1f-separated line per
#   LEFTOVER  <suffix> <replica id> <host>  RUV element naming a removed host
#   CLEANING  <suffix> <replica id>         nsds5ReplicaCleanRUV value
#   ABORTING  <suffix> <replica id>         nsds5ReplicaAbortCleanRUV value
#   UNREADABLE                              no replica entry, one without an RUV,
#                                           or one whose suffix is not readable
# (The first ':'-field of a clean value is the replica ID.)
removed_host_ruv_elements() {
  awk -v hosts="$TARGET_HOSTS" '
    BEGIN {
      n = split(tolower(hosts), list, ",")
      for (i = 1; i <= n; i++) { h = list[i]; gsub(/^ +| +$/, "", h); if (h != "") removed[h] = 1 }
    }
    function flush(   i) {
      if (!in_entry) return
      if (!has_ruv || (suffix == "" && found > 0)) print "UNREADABLE"
      else for (i = 1; i <= found; i++) print kind[i] "\037" suffix "\037" item[i]
      in_entry = 0; has_ruv = 0; suffix = ""; found = 0
    }
    { key = tolower($1) }
    key == "dn:" || key == "dn::" { flush(); in_entry = 1; entries++ }
    key == "nsds5replicaroot:" { sub(/^[^:]+: /, ""); suffix = $0 }
    key == "nsds50ruv:" { has_ruv = 1 }
    key == "nsds50ruv:" && $2 == "{replica" && $4 ~ /^ldaps?:\/\// {
      host = tolower($4); sub(/^ldaps?:\/\//, "", host); sub(/}$/, "", host); sub(/:[0-9]+$/, "", host)
      if (host in removed) { found++; kind[found] = "LEFTOVER"; item[found] = $3 "\037" host }
    }
    key == "nsds5replicacleanruv:" || key == "nsds5replicaabortcleanruv:" {
      split($2, f, ":"); found++; item[found] = f[1]
      kind[found] = (key == "nsds5replicacleanruv:") ? "CLEANING" : "ABORTING"
    }
    END { flush(); if (!entries) print "UNREADABLE" }'
}

# Issue CleanAllRUV for a replica ID on a suffix under a task name of its own.
# Force cleaning, as IPA does: the removed host's changes can no longer arrive.
reclean_seq=0
reclean_ruv() {
  local suffix="$1" rid="$2" task_cn
  reclean_seq=$(( reclean_seq + 1 ))
  task_cn="cb-cleanallruv-${rid}-$(date +%s)-${reclean_seq}"
  set_op_timeout || return 0  # not reached: a round starts by TIMEOUT_SECONDS - 60
  echo "Re-issuing CleanAllRUV for replica ID ${rid} on '${suffix}' as task '${task_cn}'"
  if ! printf '%s\n' \
       "dn: cn=${task_cn},cn=cleanallruv,cn=tasks,cn=config" \
       "objectclass: top" \
       "objectclass: extensibleObject" \
       "cn: ${task_cn}" \
       "replica-base-dn: ${suffix}" \
       "replica-id: ${rid}" \
       "replica-force-cleaning: yes" \
     | timeout -k 5 "$op_timeout" ldapadd "${LDAP_BIND[@]}" 2>&1; then
    echo "  adding the task returned non-zero (it may still have been added); will re-check on next poll"
  fi
}

reclean_rounds=0
idle_since=""
while true; do
  # A poll that started before the timeout is finished and followed by one more,
  # so a clean that ends while a slow poll runs is not reported as a timeout.
  update_elapsed
  poll_started="$elapsed"
  pending_cleanallruv=""
  pending_agreements=""
  pending_ruv=""
  hold_reclean=""
  leftovers=()
  abort_commands=""
  reclean_commands=""

  # Check 1: in-flight CleanAllRUV (and abort-CleanAllRUV) tasks.
  # The task-type containers (cn=cleanallruv / cn=abort cleanallruv) are permanent
  # entries in 389-ds, so a subtree search would always match the container node
  # itself and report "active" forever.  Use onelevel scope so only genuine child
  # task *instances* count, and exclude finished tasks (those carry nsTaskExitCode)
  # so a lingering completed entry cannot block.  Empty result = converged.
  for task_base in "cn=cleanallruv,cn=tasks,cn=config" "cn=abort cleanallruv,cn=tasks,cn=config"; do
    if ! ldap_result="$(ldapq one "$task_base" "(&(objectclass=*)(!(nsTaskExitCode=*)))" dn)"; then
      pending_cleanallruv="${pending_cleanallruv} [CleanAllRUV tasks under '${task_base}' could not be read]"
      hold_reclean=1
    elif grep -qi "^dn:" <<< "$ldap_result"; then
      pending_cleanallruv="${pending_cleanallruv} [CleanAllRUV task still active under '${task_base}']"
      hold_reclean=1
    fi
  done

  # Actively remove any agreements still pointing at the removed hosts before
  # re-checking convergence.  Legacy "meTo<host>" agreements survive
  # 'ipa server-del', so without this the check below would never converge.
  delete_lingering_agreements

  # Check 2: lingering replication agreements for the removed hosts.
  if ! ldap_result="$(ldapq sub "cn=mapping tree,cn=config" "$HOST_FILTER" nsDS5ReplicaHost dn)"; then
    pending_agreements=" [Replication agreements could not be read]"
  elif grep -qi "^dn:" <<< "$ldap_result"; then
    lingering="$(grep -i "^nsDS5ReplicaHost:" <<< "$ldap_result" | awk '{print $2}' | sort -u | tr '\n' ',' | sed 's/,$//' || true)"
    pending_agreements=" [Lingering replication agreement(s) for host(s): ${lingering}]"
  fi

  # Check 3: RUV elements still naming a removed host, and cleans running here.
  # With CHECK_RUV=false only the cleans count, and nothing is re-issued.
  if ruv_ldif="$(ldapq sub "cn=mapping tree,cn=config" "(objectclass=nsds5replica)" \
                   nsDS5ReplicaRoot nsds50ruv nsds5ReplicaCleanRUV nsds5ReplicaAbortCleanRUV)"; then
    ruv_records="$(removed_host_ruv_elements <<< "$ruv_ldif")"
  else
    ruv_records="UNREADABLE"
  fi
  while IFS=$'\x1f' read -r kind suffix rid host; do
    case "$kind" in
      LEFTOVER)
        if [[ "${CHECK_RUV,,}" == "false" ]]; then
          continue
        fi
        pending_ruv="${pending_ruv} [RUV of '${suffix}' still lists removed host ${host} as replica ID ${rid}]"
        leftovers+=("${suffix}"$'\x1f'"${rid}")
        reclean_commands+="       dsconf slapd-<INSTANCE> repl-tasks cleanallruv --suffix '${suffix}' --replica-id ${rid} --force-cleaning"$'\n'
        ;;
      CLEANING)
        pending_ruv="${pending_ruv} [CleanAllRUV of replica ID ${rid} on '${suffix}' still running here]"
        hold_reclean=1
        abort_commands+="       dsconf slapd-<INSTANCE> repl-tasks abort-cleanallruv --suffix '${suffix}' --replica-id ${rid}"$'\n'
        ;;
      ABORTING)
        pending_ruv="${pending_ruv} [Abort of CleanAllRUV of replica ID ${rid} on '${suffix}' still running here]"
        hold_reclean=1
        ;;
      UNREADABLE)
        pending_ruv="${pending_ruv} [Replica RUVs could not be read completely]"
        hold_reclean=1
        ;;
    esac
  done <<< "$ruv_records"

  # Re-issue CleanAllRUV for the elements that stay (see the header).
  update_elapsed
  if [[ ${#leftovers[@]} -eq 0 || -n "$hold_reclean" ]]; then
    idle_since=""
  else
    idle_since="${idle_since:-$elapsed}"
    if (( elapsed >= RUV_RECLEAN_GRACE_SECONDS + RUV_RECLEAN_STAGGER_SECONDS
          && elapsed - idle_since >= RUV_RECLEAN_SETTLE_SECONDS
          && reclean_rounds < RUV_RECLEAN_MAX_ROUNDS
          && elapsed <= TIMEOUT_SECONDS - 60 )); then
      reclean_rounds=$(( reclean_rounds + 1 ))
      for leftover in "${leftovers[@]}"; do
        update_elapsed
        if (( elapsed > TIMEOUT_SECONDS - 60 )); then
          break
        fi
        reclean_ruv "${leftover%%$'\x1f'*}" "${leftover#*$'\x1f'}"
      done
      idle_since=""
    fi
  fi

  update_elapsed
  if [[ -z "$pending_cleanallruv" && -z "$pending_agreements" && -z "$pending_ruv" ]]; then
    echo "SUCCESS: FreeIPA replication cleanup converged for '${TARGET_HOSTS}' on ${LDAP_URI} after ${elapsed}s."
    exit 0
  fi

  if [[ "$poll_started" -ge "$TIMEOUT_SECONDS" ]]; then
    # Keep "TIMEOUT after": VerifyReplicationCleanupService matches it to tell this timeout from a run that never got here.
    # Emit the actionable diagnostic to stderr so the salt cmd.run surfaces it as the failure reason
    # (SaltErrorResolver pulls this command's Stderr; see orchestrator-salt stderrcommands.yaml).
    {
      echo "TIMEOUT after ${elapsed}s waiting for FreeIPA replication cleanup on ${LDAP_URI} for hosts '${TARGET_HOSTS}'."
      echo "Still pending:${pending_cleanallruv}${pending_agreements}${pending_ruv}"
      echo ""
      echo "Action items (<INSTANCE> is the realm with '.' replaced by '-', see 'dsctl -l'):"
      echo "  1. On ${LDAP_URI} inspect 'cn=cleanallruv,cn=tasks,cn=config' for stuck tasks:"
      echo "       ldapsearch ${LDAP_BIND_HINT}"
      echo "         -b 'cn=cleanallruv,cn=tasks,cn=config' -s sub '(objectclass=*)'"
      echo "  2. If a CleanAllRUV task is wedged, abort it:"
      if [[ -n "$abort_commands" ]]; then
        printf '%s' "$abort_commands"
      else
        echo "       dsconf slapd-<INSTANCE> repl-tasks abort-cleanallruv --suffix '<suffix>' --replica-id <rid>"
      fi
      if [[ -n "$reclean_commands" ]]; then
        echo "  3. Clean the replica IDs still listed in an RUV with a new task (this check re-issued CleanAllRUV"
        echo "     ${reclean_rounds} time(s); a clean still running must be aborted first)."
        echo "     'ipa-replica-manage clean-dangling-ruv' cleans nothing while the finished task entry exists (about an hour):"
        printf '%s' "$reclean_commands"
        echo "  4. Then retry the scaling operation."
      else
        echo "  3. Then retry the scaling operation."
      fi
    } >&2
    exit 1
  fi

  echo "Waiting for replication cleanup on ${LDAP_URI} (elapsed ${elapsed}s / ${TIMEOUT_SECONDS}s):${pending_cleanallruv}${pending_agreements}${pending_ruv}"
  sleep "$POLL_INTERVAL_SECONDS"
done
