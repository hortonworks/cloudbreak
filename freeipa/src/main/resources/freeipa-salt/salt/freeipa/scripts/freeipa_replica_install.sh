#!/usr/bin/env bash

set -e

function cleanup() {
  kdestroy
}

trap cleanup EXIT

FQDN=$(hostname -f)
# Get the ipaddresses of the host
IPADDRS=$(hostname -i)
echo "The ipaddresses of the host are $IPADDRS"
# Get the first ipaddress. %% removes longest matching pattern in the end. ' *' pattern matches all but the first ipaddress.
IPADDR="${IPADDRS%% *}"
echo "The first ipaddress of the host is $IPADDR"

if [ ! -f /etc/resolv.conf.orig ]; then
  cp /etc/resolv.conf /etc/resolv.conf.orig
fi

# On a retry after a prior attempt already completed ipa-replica-install, skip the entire
# destructive reinstall (uninstall -> pre-join cleanup gate -> client/replica install) and only
# re-verify replication health in place. Reinstalling would tear down a working replica and leave a
# topology-plugin-managed agreement on the peer that raw ldapdelete cannot remove (err=53),
# dead-locking the cleanup gate. The marker is written only after ipa-replica-install below
# succeeds, so a failed install still triggers a full destructive retry.
if [ -f /var/log/freeipa_replica_install_completed ]; then
  echo "Prior attempt already completed ipa-replica-install for $FQDN; skipping reinstall and re-verifying replication health in place"
else

# Resolve only through the seed while joining it. ipa-replica-install --setup-dns points
# resolv.conf back to this server in its last step, so this must only be applied when that install
# is going to run: applying it on the skip-reinstall path above would leave the replica resolving
# through the seed alone.
install -m644 /etc/resolv.conf.install /etc/resolv.conf

if [ -f /var/log/ipareplica-install.log ] || [ -f /etc/ipa/default.conf ] || [ -f /var/lib/ipa/sysrestore/sysrestore.state ]; then
# Uninstall runs only if there was a prior attempt that left a partial install. It is skipped on a fresh node to avoid the time consuming operation

# The uninstall is a best-effort teardown before re-join. When the DS instance is already absent
# (fresh node, or a prior failed attempt already tore it down) ipa-server-install exits non-zero with
# "No serverid present in sysrestore file" / "not configured". That is a no-op, not a failure, and must
# not abort the re-join under 'set -e'. Genuine uninstall failures are still surfaced.
uninstall_rc=0
uninstall_out="$(ipa-server-install --unattended --uninstall --ignore-topology-disconnect --ignore-last-of-role 2>&1)" || uninstall_rc=$?
echo "$uninstall_out"
if [ "$uninstall_rc" -ne 0 ]; then
  if echo "$uninstall_out" | grep -qiE 'No serverid present in sysrestore|not configured'; then
    echo "DS instance already absent — treating uninstall as a no-op."
  else
    echo "ipa-server-install --uninstall failed (rc=$uninstall_rc) for a non-idempotency reason; aborting"
    exit "$uninstall_rc"
  fi
fi

fi # uninstall gate end

# A failed prior attempt can leave dirsrv's GSSAPI credential cache (owned by the dirsrv user, uid
# 389 -> /tmp/krb5cc_389) latched onto a stale/expired ticket. The freshly installed dirsrv would
# reuse that cache and its outbound replication binds would fail silently. dirsrv is stopped by the
# uninstall above, so remove the cache now to force the next dirsrv to rebuild credentials from its
# keytab.
rm -f /tmp/krb5cc_389

ipa-client-install \
  --server "$FREEIPA_TO_REPLICATE" \
  --realm "$REALM" \
  --domain "$DOMAIN" \
  --mkhomedir \
  --hostname "$FQDN" \
  --ip-address "$IPADDR" \
  --principal "$ADMIN_USER" \
  --password "$FPW" \
  --unattended \
  --force-join \
  --ssh-trust-dns \
  --no-ntp

# This runs after ipa-client-install, which has written the IPA CA to /etc/ipa/ca.crt: the peer
# is read over LDAPS, verified by that CA. A simple bind over plain LDAP would send the Directory
# Manager password in clear text, and a peer that requires secure binds
# (nsslapd-require-secure-binds) refuses it.
if [ -x /opt/salt/scripts/freeipa_check_replication_cleanup.sh ]; then
  echo "Waiting for FreeIPA replication cleanup on peer $FREEIPA_TO_REPLICATE before re-joining as $FQDN"
  # Non-fatal on purpose. The cleanup script can only ldapdelete un-managed "meTo<host>" orphans;
  # if a prior partial install left a topology-plugin-managed agreement, ldapdelete is refused
  # (err=53) and the gate can never converge. That agreement is removed topology-correctly by the
  # "ipa server-del $FQDN" below, so this gate must NOT abort the re-join.
  # A short timeout (60 s; at most about 130 s when LDAP calls hang) keeps the common case
  # (already-clean, or an un-managed orphan that deletes immediately) fast without burning the
  # full window on an entry only server-del can fix.
  # The RUV elements of $FQDN do not count: until that server-del, the peer's RUV may still list
  # $FQDN by right. Cleans running on the peer still count.
  if ! LDAP_URI="ldaps://$FREEIPA_TO_REPLICATE" LDAPTLS_CACERT=/etc/ipa/ca.crt TARGET_HOSTS="$FQDN" FPW="$FPW" \
       TIMEOUT_SECONDS=60 CHECK_RUV=false /opt/salt/scripts/freeipa_check_replication_cleanup.sh; then
    echo "Pre-join replication cleanup did not fully converge (a topology-managed agreement, a clean still running, or the peer could not be read over LDAPS; see the output above); proceeding — 'ipa server-del $FQDN' below will remove a topology-managed agreement topology-correctly"
  fi
else
  echo "Replication cleanup check script not present (cluster predates the feature); skipping cleanup gate before re-joining as $FQDN"
fi

echo "$FPW" | kinit $ADMIN_USER
# hostname is set to FQDN for FreeIPA server. We need the short one, without domain here
HOSTNAME=$(hostname -s)
REVERSE_IP=$(echo "$IPADDR" | awk -F. '{print $4"."$3"." $2"."$1}')

echo "Check A record for ${HOSTNAME}"
if ! ipa dnsrecord-find {{ pillar['freeipa']['domain'] }}. "--name=${HOSTNAME}" "--a-rec=${IPADDR}" --all; then
  echo "Missing A record for ${HOSTNAME} with ${IPADDR}. Adding..."
  ipa dnsrecord-add {{ pillar['freeipa']['domain'] }}. "${HOSTNAME}" "--a-rec=${IPADDR}"
fi

if ! ipa dnsrecord-find {{ pillar['freeipa']['domain'] }}. "--name=${HOSTNAME}" "--a-rec=${IPADDR}" --all; then
  echo "Failed to set DNS A-record for ${HOSTNAME}"
  false
fi

for zone in $(ipa dnszone-find --raw | grep "idnsname:.*\.in-addr\.arpa\." | cut -d':' -f2 | awk '{ print length, $0 }' | sort -n -r | awk '{ print $2 }' | xargs)
do
    ZONE_NET=${zone//.in-addr.arpa./}
    if echo "$REVERSE_IP" | grep -qE "\.$ZONE_NET$"; then
        REVERSE_RECORD_NAME=$(echo "$REVERSE_IP" | sed "s/\.$ZONE_NET$//g")
        # dnsrecord-add must either add the record or modify it
        if ! ipa dnsrecord-find "$zone" "--name=$REVERSE_RECORD_NAME" "--ptr-rec=${FQDN}."; then
          echo "Missing PTR record for ${FQDN}, creating ${REVERSE_RECORD_NAME}"
          ipa dnsrecord-add "$zone" "$REVERSE_RECORD_NAME" "--ptr-rec=${FQDN}."
        fi
        if ipa dnsrecord-find "$zone" "--name=$REVERSE_RECORD_NAME" "--ptr-rec=${FQDN}."; then
          echo "PTR record for ${FQDN} with ${REVERSE_RECORD_NAME} already exists"
          break
        else
          echo "Failed to set Reverse DNS PTR-record for ${FQDN}"
          false
        fi
    fi
done

if ipa server-find "$FQDN"; then
  echo "Cleaning up a prior installation for $FQDN. Deleting the server."
  ipa server-del --ignore-topology-disconnect --ignore-last-of-role --force "$FQDN"
fi

ipa topologysuffix-find | grep "Suffix name" | cut -f2 -d":" | cut -f2 -d" " | while read -r SUFFIX; do
  ipa topologysegment-find "--leftnode=$FQDN" "$SUFFIX" | grep "Segment name" | while read -r SEGMENT; do
    echo "Cleaning up a prior installation for $FQDN. Deleting the topology segment $SEGMENT for $SUFFIX."
    ipa topologysegment-del --continue "$SUFFIX" "$SEGMENT"
  done
  ipa topologysegment-find "--rightnode=$FQDN" "$SUFFIX" | grep "Segment name" | while read -r SEGMENT; do
    echo "Cleaning up a prior installation for $FQDN. Deleting the topology segment $SEGMENT for $SUFFIX."
    ipa topologysegment-del --continue "$SUFFIX" "$SEGMENT"
  done
done

if ipa hostgroup-show ipaservers | grep "$FQDN"; then
  echo "Cleaning up ipaservers host group for $FQDN"
  ipa hostgroup-remove-member ipaservers "--hosts=$FQDN"
fi

FORWARDERS=$(grep -Ev '^#|^;' /etc/resolv.conf.orig | grep nameserver | awk '{print "--forwarder " $2}')

if [[ "${FORWARDERS}" == *" 169.254."* ]]; then
  echo "IPA does not work with link-local IP addresses, so not using it as the forwarder"
  FORWARDERS="--forwarder $FREEIPA_TO_REPLICATE_IP --auto-forwarders "
  cp /etc/resolv.conf.orig /etc/resolv.conf
fi

echo "Forwarders to use: [$FORWARDERS]"

ipa-replica-install \
          --setup-ca \
          --principal "$ADMIN_USER" \
          --admin-password "$FPW" \
          --setup-dns \
          --auto-reverse \
{%- if salt['pillar.get']('freeipa:reverseZones') %}
  {%- for zone in salt['pillar.get']('freeipa:reverseZones').split(',') %}
          --reverse-zone {{ zone }} \
  {%- endfor %}
{%- endif %}
          --allow-zone-overlap \
          --ssh-trust-dns \
          --mkhomedir \
          --ip-address "$IPADDR" \
          $FORWARDERS \
          --force-join \
{%- if not salt['pillar.get']('freeipa:dnssecValidationEnabled') %}
          --no-dnssec-validation \
{%- endif %}
          --unattended \
{%- if grains['os_family'] == 'RedHat' and grains['osmajorrelease'] | int == 7 %}
          --no-ntp \
{%- endif %}
          --dirsrv-config-file /opt/salt/initial-ldap-conf.ldif

# Mark the replica install as completed so a subsequent retry (e.g. if the health gate below does
# not converge within its window) re-verifies in place instead of reinstalling.
echo "$(date +%Y-%m-%d:%H:%M:%S)" > /var/log/freeipa_replica_install_completed
fi

{%- if grains['os_family'] == 'RedHat' and grains['osmajorrelease'] | int >= 8 %}
echo "Verifying FreeIPA replication health after replica install"

# True when the peer's replication agreement to THIS replica is stuck in the
# terminal "startReplication decoding error" state. In FIPS mode the domain-suffix
# agreement can be poisoned during ipa-replica-install: the peer's first incremental
# races this replica's dirsrv NSS/FIPS init, so this replica answers the
# startReplication extended op with an empty bvdata field. The peer's decoder fails
# and marks the agreement "requires administrator action" (nsds5replicaLastUpdateStatus
# code (4), "Replication is aborting" / "decoding error"). That state is terminal --
# neither re-verification nor an ipactl restart clears it; only a re-initialization does.
# Queried on the peer over GSSAPI as admin (same read path the health gate uses); the
# nsDS5ReplicaHost filter scopes the match to the peer->this-replica agreement, and the
# code-(4) grep ignores the healthy o=ipaca agreement (which is created later, in
# --setup-ca after TLS is up, and is not affected).
peer_agmt_has_decoding_error() {
  echo "$FPW" | kinit "$ADMIN_USER" >/dev/null 2>&1 || return 1
  ldapsearch -o ldif-wrap=no -LLL -Y GSSAPI -Q -H "ldap://$FREEIPA_TO_REPLICATE" \
    -b "cn=mapping tree,cn=config" \
    "(&(objectclass=nsds5replicationagreement)(nsDS5ReplicaHost=$FQDN))" \
    nsds5replicaLastUpdateStatus 2>/dev/null \
  | grep -qiE 'nsds5replicaLastUpdateStatus:.*(error \(4\)|replication is aborting|decoding error)'
}

# The local LDAPI socket for this instance (EXTERNAL bind, no password) -- same path the
# health gate uses.
local_ldapi_uri() {
  echo "ldapi://%2Frun%2Fslapd-$(echo "$REALM" | tr '.' '-').socket"
}

# DN of this replica's DOMAIN-suffix replica node under cn=mapping tree,cn=config. The
# domain "meTo<seed>" agreements live directly beneath it. Scoping searches here (rather than
# the whole mapping tree) is required: the CA-suffix agreement under
# cn=replica,cn=o\=ipaca,... also carries nsDS5ReplicaHost=<seed>, so a host-only filter over
# the whole tree would match it too. The suffix's '=' and ',' are backslash-escaped so the
# suffix forms a single RDN value.
domain_replica_base_dn() {
  local suffix esc
  suffix="dc=${DOMAIN//./,dc=}"
  esc="${suffix//=/\\=}"
  esc="${esc//,/\\,}"
  echo "cn=replica,cn=${esc},cn=mapping tree,cn=config"
}

# True when THIS replica's own domain-suffix agreement to the seed ($FREEIPA_TO_REPLICATE)
# is wedged on "Can't acquire busy replica": the seed's domain replica is being held by
# ANOTHER supplier's connection (an orphaned/held exclusive-access lock -- the CB-34105
# family), so this replica can never acquire it to push its own updates. The lock lives on
# the seed, not on this node. Read locally over LDAPI/EXTERNAL (no password); scoped to the
# domain-suffix replica node so only the domain (not the CA) agreement to the seed is matched.
# Any busy status matches on purpose, without also requiring nsds5replicaLastUpdateEnd=1970 or
# nsds5replicaUpdateInProgress: 389-ds only writes those once the replica is acquired (a busy
# attempt never touches them), so they don't mark the busy state itself. This runs only after
# the health gate has failed for its whole window, so the busy state has persisted, and the
# remedy (no local restart, fail and retry) is the same whatever the last update end time is.
# See CB-34766.
local_agmt_busy_to_seed_locked() {
  ldapsearch -o ldif-wrap=no -LLL -Y EXTERNAL -H "$(local_ldapi_uri)" \
    -b "$(domain_replica_base_dn)" \
    "(&(objectclass=nsds5replicationagreement)(nsDS5ReplicaHost=$FREEIPA_TO_REPLICATE))" \
    nsds5replicaLastUpdateStatus 2>/dev/null \
  | grep -qiE 'nsds5replicaLastUpdateStatus:.*acquire busy replica'
}

# Engineer-facing dump of this replica's domain-suffix agreement(s) to the seed, with live
# replication status, for troubleshooting the busy-lock case.
print_local_agmt_to_seed() {
  ldapsearch -o ldif-wrap=no -LLL -Y EXTERNAL -H "$(local_ldapi_uri)" \
    -b "$(domain_replica_base_dn)" \
    "(&(objectclass=nsds5replicationagreement)(nsDS5ReplicaHost=$FREEIPA_TO_REPLICATE))" \
    cn nsds5replicaLastUpdateStatus nsds5replicaLastUpdateStart nsds5replicaLastUpdateEnd nsds5replicaUpdateInProgress 2>/dev/null \
  | awk '
      /^dn:/ { if (st) printf "agmt=%s status=\x27%s\x27 start=%s end=%s inProgress=%s; ", cn, st, start, end, inp; cn=st=start=end=inp="" }
      /^cn:/ { cn=$2 }
      /^nsds5replicaLastUpdateStatus:/ { sub(/^[^:]+: /,""); st=$0 }
      /^nsds5replicaLastUpdateStart:/ { start=$2 }
      /^nsds5replicaLastUpdateEnd:/   { end=$2 }
      /^nsds5replicaUpdateInProgress:/ { inp=$2 }
      END { if (st) printf "agmt=%s status=\x27%s\x27 start=%s end=%s inProgress=%s", cn, st, start, end, inp }'
}

if [ -x /opt/salt/scripts/freeipa_verify_replica_health.sh ]; then
  gate_rc=0
  /opt/salt/scripts/freeipa_verify_replica_health.sh || gate_rc=$?
  if [ "$gate_rc" -ne 0 ]; then
    if peer_agmt_has_decoding_error; then
      # Terminal startReplication decoding error (FIPS): re-initialize this replica's
      # domain suffix from the peer. By now this replica's dirsrv NSS/TLS is fully up,
      # so the re-init's startReplication handshake succeeds and resets the agreement
      # out of "requires administrator action". ipa-replica-manage re-initialize is
      # synchronous (blocks until the total re-init completes) and re-inits only the
      # domain suffix -- exactly the poisoned agreement; -p uses the Directory Manager
      # password (freeipa:password). Non-fatal on its own: the final health gate below
      # is the single authority on whether the replica may proceed.
      echo "Replication health gate failed with a startReplication decoding error on the peer->${FQDN} agreement; re-initializing the domain suffix from $FREEIPA_TO_REPLICATE"
      ipa-replica-manage re-initialize --from "$FREEIPA_TO_REPLICATE" -p "$FPW" \
        || echo "ipa-replica-manage re-initialize returned non-zero; re-verifying replication health before deciding"
    elif local_agmt_busy_to_seed_locked; then
      # This replica's domain-suffix agreement to the seed ($FREEIPA_TO_REPLICATE) is wedged
      # on "Can't acquire busy replica": the seed's domain replica is held by ANOTHER supplier's
      # connection -- an orphaned exclusive-access lock (CB-34105 family; typically seen with
      # nsds5replicaLastUpdateEnd=19700101000000Z, i.e. no successful session since the agreement
      # was loaded -- the actual values are logged below). The lock lives on the seed, not on
      # this node, so neither a re-initialization nor the local IPA-stack restart below can
      # release it; a local restart would only burn the health-gate window. We deliberately do
      # NOT restart a healthy in-service master to force the release. Fail now so the operation
      # retries; by then the holder's session should be gone (clean replication teardown on node
      # removal) or reaped by TCP keepalive. The stderr message below is surfaced to the end user
      # as the failure reason, so it must stay free of internal ticket IDs and low-level
      # replication jargon; the engineer-facing detail goes to stdout for the collected node
      # logs. See CB-34766 / CB-34105.
      echo "Replica ${FQDN} domain-suffix agreement to seed ${FREEIPA_TO_REPLICATE} is stuck on 'Can't acquire busy replica'; the exclusive-access lock is held on the seed and cannot be cleared from here, and a local IPA-stack restart would not help, so the in-service master is not being restarted. Agreement: $(print_local_agmt_to_seed)"
      echo "FreeIPA replication with another FreeIPA server could not be established because it is temporarily busy. The operation will be retried." >&2
      exit 1
    elif [ "$gate_rc" -eq 3 ]; then
      # The gate saw no agreement broken, and an agreement of this replica completed a
      # session, so its dirsrv is not latched onto a stale ccache. What is left is named in
      # the gate's "RESULT:" line: idle agreements the other direction / other suffix could
      # not vouch for yet, peers that could not be queried or host no agreement, or a failed
      # admin kinit. The restart below would fix none of these and would reset every
      # agreement of this replica back to idle, so only give replication another window.
      # When every agreement of this replica is idle the gate returns 1 instead and the
      # restart below still runs.
      echo "Replication health gate saw no broken agreement (see its RESULT line for what is unresolved); not restarting the IPA stack, re-verifying"
    else
      echo "Replication health gate failed; breaking stale dirsrv ccache latch and restarting the IPA stack"
      # A plain 'ipactl restart' re-reads the poisoned external ccache. Stop the
      # whole stack, delete the stale ccache while dirsrv is down (forcing it to
      # rebuild from its keytab), then start everything back in dependency order
      # so the KDC/CA come up clean before dirsrv attempts GSSAPI replication.
      ipactl stop || true
      rm -f /tmp/krb5cc_389
      ipactl start || true
    fi
    if ! /opt/salt/scripts/freeipa_verify_replica_health.sh; then
      echo "Replication still unhealthy on re-verification — replica install cannot proceed"
      exit 1
    fi
  fi
  echo "FreeIPA replication health verified successfully"
else
  echo "Replication health check script not present (cluster predates the feature); skipping replication health gate"
fi
{%- endif %}

set +e

# Id range initialization is after 'set +e' to not fail the state. FreeIPA installation/repair shouldn't fail because of this.
echo "Try to initialize DNA ID range on replica"
ipa -e in_server=True console /opt/salt/scripts/initdnarange.py
echo "Finished initializing DNA ID range on replica"
