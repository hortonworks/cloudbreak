{%- set postgres_fqdn = salt['grains.get']('fqdn') %}
{%- set postgres_host = salt['grains.get']('host') %}
{%- set cm_keytab = salt['pillar.get']('keytab:CM') %}
#!/usr/bin/env bash
set -e

function cleanup() {
  kdestroy
}

trap cleanup EXIT

CM_KEYTAB_FILE={{ cm_keytab.path }}
CM_PRINCIPAL={{ cm_keytab.principal }}
CERTS_DIR={{ postgres_directory }}/certs
PGSQL_PRINCIPAL=postgres/{{ postgres_fqdn }}

source /opt/salt/scripts/embeddeddb_cert_utils.sh

if [ -e ${CERTS_DIR}/old_cert_sn ]
then
  content=$(<"${CERTS_DIR}/old_cert_sn")
  if [ -n "$content" ] && [[ "$content" =~ [0-9] ]];
  then
    kinit -kt ${CM_KEYTAB_FILE} ${CM_PRINCIPAL}
    revoke_postgres_owned_certs "${CERTS_DIR}/old_cert_sn"
  else
    echo "$(date '+%d/%m/%Y %H:%M:%S') - Old certificate serial number missing, possible reason: missing from FreeIPA server or it is already expired, thus revocation is not necessary."
  fi
fi

rm -f ${CERTS_DIR}/postgres_bkp.key
rm -f ${CERTS_DIR}/postgres_bkp.cert
rm -f ${CERTS_DIR}/old_cert_sn
rm -f ${CERTS_DIR}/new_cert_sn

set +e
