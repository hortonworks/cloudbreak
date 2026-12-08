/opt/salt/scripts/embeddeddb_cert_utils.sh:
  file.managed:
    - makedirs: True
    - user: root
    - group: postgres
    - mode: 750
    - source: salt://postgresql/embeddeddb-cert-rotate/scripts/embeddeddb_cert_utils.sh
