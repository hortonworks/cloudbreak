#!/usr/bin/env bash

set -euo pipefail

# Only the script tests override the paths through the environment, the Salt state passes none of them
CM_PROCESS_DIR=${CM_PROCESS_DIR:-/var/run/cloudera-scm-agent/process}
KAFKA_CLIENT_CONF=${KAFKA_CLIENT_CONF:-/etc/kafka/conf/kafka-client.conf}
KAFKA_ACLS_TIMEOUT_SECONDS=120
# CM resolves the {{CM_AUTO_TLS}} placeholder of the client truststore configs to this shared truststore
AUTO_TLS_TRUSTSTORE=${AUTO_TLS_TRUSTSTORE:-/var/lib/cloudera-scm-agent/agent-cert/cm-auto-global_truststore.jks}
# The log is kept after the run and collected into the diagnostics bundle (vm-logs.json), the temporary files of the check are removed on exit
LOG_FILE=${LOG_FILE:-/var/log/kraft_acl_check.log}

# The log holds the cluster ACLs, so only root may read it
umask 077

# The progress messages go to stdout, which ends up in the Salt minion log, and to the log file
log() {
  echo "$1"
  echo "$(date '+%Y-%m-%d %H:%M:%S') $1" >> "$LOG_FILE"
}

# The failure reasons are written to stderr, because the script is registered in salt/stderrcommands.yaml, so Cloudbreak reports stderr as the error message
fail() {
  echo "$(date '+%Y-%m-%d %H:%M:%S') $1" >> "$LOG_FILE"
  echo "$1" >&2
  exit 1
}

log "Starting the KRaft cluster ACL check on $(hostname -f)"

# Dedicated credential cache, otherwise the check would overwrite the default one of the broker node
work_dir=$(mktemp -d "${TMPDIR:-/tmp}/kraft-acl-check.XXXXXX")
export KRB5CCNAME="$work_dir/krb5cc"
trap 'kdestroy > /dev/null 2>&1 || true; rm -rf "$work_dir"' EXIT

# CM keeps the process directories of the previous role starts, the newest one has the current keytab of the broker
broker_process_dir=$(ls -1dt "$CM_PROCESS_DIR"/*-KAFKA_BROKER 2> /dev/null | head -n 1 || true)
if [ -z "$broker_process_dir" ]; then
  fail "No Kafka broker process directory found under $CM_PROCESS_DIR, the KRaft cluster ACLs cannot be verified."
fi
kafka_keytab="$broker_process_dir/kafka.keytab"
if [ ! -f "$kafka_keytab" ]; then
  fail "No kafka.keytab found in $broker_process_dir, the KRaft cluster ACLs cannot be verified."
fi
log "Using Kafka keytab $kafka_keytab"

keytab_entries=$(klist -kte "$kafka_keytab" 2>&1) || fail "Reading the keytab $kafka_keytab failed: $keytab_entries"
# The broker keytab contains other service principals too (e.g. cc_metric_reporter), only the kafka service principal may list the cluster ACLs
kafka_principal=$(awk '$4 ~ /^kafka\// {print $4; exit}' <<< "$keytab_entries")
if [ -z "$kafka_principal" ]; then
  fail "No kafka service principal found in $kafka_keytab, the KRaft cluster ACLs cannot be verified."
fi
log "Using Kafka principal $kafka_principal"

kinit_output=$(kinit -kt "$kafka_keytab" "$kafka_principal" 2>&1) || fail "Kerberos login failed with the principal $kafka_principal: $kinit_output"

if [ ! -f "$KAFKA_CLIENT_CONF" ]; then
  fail "Kafka client configuration $KAFKA_CLIENT_CONF is missing, the KRaft cluster ACLs cannot be verified."
fi

bootstrap_server=$(awk -F'=' '/^bootstrap\.servers/ {print $2; exit}' "$KAFKA_CLIENT_CONF" | tr -d '[:space:]')
if [ -z "$bootstrap_server" ]; then
  fail "No bootstrap.servers entry in $KAFKA_CLIENT_CONF, the KRaft cluster ACLs cannot be verified."
fi
log "Using bootstrap server $bootstrap_server"

# CM writes an empty ssl.truststore.location into the client configuration when the truststore of the Kafka gateway was never set, e.g. the gateway
# truststore config was introduced by a runtime upgrade and CM did not backfill the Auto-TLS placeholder. On an Auto-TLS cluster CM would set the
# shared Auto-TLS truststore there, so the check uses a copy of the client configuration with that truststore and leaves the CM managed file untouched.
kafka_client_conf="$KAFKA_CLIENT_CONF"
truststore_hint=""
if grep -qE '^ssl\.truststore\.location=[[:space:]]*$' "$KAFKA_CLIENT_CONF"; then
  if [ "${AUTO_TLS_ENABLED:-false}" = "true" ] && [ -s "$AUTO_TLS_TRUSTSTORE" ]; then
    kafka_client_conf="$work_dir/kafka-client.conf"
    sed -E "s|^ssl\.truststore\.location=[[:space:]]*$|ssl.truststore.location=$AUTO_TLS_TRUSTSTORE|" "$KAFKA_CLIENT_CONF" > "$kafka_client_conf"
    log "ssl.truststore.location is empty in $KAFKA_CLIENT_CONF, the check uses the Auto-TLS truststore $AUTO_TLS_TRUSTSTORE instead."
  else
    log "ssl.truststore.location is empty in $KAFKA_CLIENT_CONF and the Auto-TLS truststore cannot be used (Auto-TLS enabled: ${AUTO_TLS_ENABLED:-false})."
    truststore_hint=" ssl.truststore.location is empty in $KAFKA_CLIENT_CONF, set the Gateway TLS/SSL Certificate Trust Store File of the Kafka service in Cloudera Manager, deploy the client configuration and retry the migration."
  fi
fi

kafka_acls_stdout="$work_dir/kafka-acls.out"
kafka_acls_stderr="$work_dir/kafka-acls.err"

# kafka-acls prints the command error with its stack trace to stdout, while the client logs go to stderr. The client logs its shutdown after the
# failure, so the error lines are picked instead of the end of the output: the command error, the innermost causes, the client errors and the
# innermost exceptions of the stack traces the client logs with them (e.g. the certificate path error behind an SSL handshake failure).
# The timestamps of the client logs are dropped and the repeated lines are reported once, so the brokers failing for the same reason report the
# same message.
STACK_TRACE_EXCEPTION_PATTERN='^(Caused by: )?[[:alnum:]_$]+(\.[[:alnum:]_$]+)+(Exception|Error)(: |$)'
kafka_acls_errors() {
  local errors
  errors=$({ grep -E '^Error while executing ACL command' "$kafka_acls_stdout" | head -n 1; grep -E '^Caused by: ' "$kafka_acls_stdout" | tail -n 2; \
    grep -E ' ERROR ' "$kafka_acls_stderr" | tail -n 3; grep -E "$STACK_TRACE_EXCEPTION_PATTERN" "$kafka_acls_stderr" | tail -n 2; } || true)
  if [ -z "$errors" ]; then
    errors=$(tail -n 5 "$kafka_acls_stderr")
  fi
  awk '{sub(/^[0-9][0-9]\/[0-9][0-9]\/[0-9][0-9] [0-9][0-9]:[0-9][0-9]:[0-9][0-9] +/, "")} !seen[$0]++ {printf "%s%s", (printed++ ? " | " : ""), $0}' \
    <<< "$errors"
}

# Lists the ACLs into acls_output, the extra arguments are passed to kafka-acls as resource filters.
# Only stdout holds the ACL listing, the client warnings on stderr could contain host names that match the principal by accident.
list_acls() {
  set +e
  timeout "$KAFKA_ACLS_TIMEOUT_SECONDS" kafka-acls --bootstrap-server "$bootstrap_server" --command-config "$kafka_client_conf" \
    --list "$@" > "$kafka_acls_stdout" 2> "$kafka_acls_stderr"
  local list_acls_exit_code=$?
  set -e
  acls_output=$(cat "$kafka_acls_stdout")
  # A successful listing could be long on a cluster with many policies, only the CLUSTER resource blocks are relevant for the check
  {
    echo "$(date '+%Y-%m-%d %H:%M:%S') kafka-acls --list $* with $kafka_client_conf exited with $list_acls_exit_code, stdout:"
    if [ "$list_acls_exit_code" -eq 0 ]; then
      awk '/^Current ACLs for resource/ {in_cluster = ($0 ~ /resourceType=CLUSTER[,)]/)} in_cluster' <<< "$acls_output"
    else
      cat "$kafka_acls_stdout"
    fi
    echo "stderr:"
    cat "$kafka_acls_stderr"
  } >> "$LOG_FILE"
  if [ "$list_acls_exit_code" -eq 124 ]; then
    fail "Listing the cluster ACLs on $bootstrap_server did not finish within $KAFKA_ACLS_TIMEOUT_SECONDS seconds. The full output is in $LOG_FILE."
  elif [ "$list_acls_exit_code" -ne 0 ]; then
    fail "Listing the cluster ACLs on $bootstrap_server failed with exit code $list_acls_exit_code: $(kafka_acls_errors).$truststore_hint The full output is in $LOG_FILE."
  fi
}

# Every resource block starts with a "Current ACLs for resource" header, only the entries of the CLUSTER resource blocks are counted.
# The principal type is written as User or USER depending on the authorizer, GROUP principals named kraft must not be counted, and DENY entries
# do not grant anything to the KRaft principal
count_kraft_cluster_acls() {
  awk '/^Current ACLs for resource/ {in_cluster = ($0 ~ /resourceType=CLUSTER[,)]/); next} in_cluster' <<< "$1" \
    | grep -iE 'principal=user:kraft([^[:alnum:]_.-]|$)' | grep -ciE 'permissionType=ALLOW([^[:alnum:]_]|$)' || true
}

# The Ranger authorizer answers the ACL filters differently per runtime: on 7.3.2 only the literal --cluster filter returns the cluster
# policies (resource name kafka-cluster), on 7.3.3 it returns nothing, because the cluster policies are reported with the name *, and
# only the match pattern type filter returns them (together with the ACLs of the other resource types)
list_acls --cluster
kraft_acl_count=$(count_kraft_cluster_acls "$acls_output")
if [ "$kraft_acl_count" -eq 0 ]; then
  log "No cluster ACL found for the KRaft principal with the literal --cluster filter, checking with the match pattern type filter."
  list_acls --cluster --resource-pattern-type match
  kraft_acl_count=$(count_kraft_cluster_acls "$acls_output")
fi
if [ "$kraft_acl_count" -eq 0 ]; then
  fail "No cluster ACL belongs to the KRaft principal on $bootstrap_server. The Zookeeper to KRaft migration requires cluster ACLs for the KRaft principal, grant them and retry the migration. The listed cluster ACLs are in $LOG_FILE."
fi

log "Found $kraft_acl_count cluster ACL entries for the KRaft principal."
