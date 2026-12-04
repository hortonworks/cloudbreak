/etc/resolv.conf.install:
  file.managed:
    - makedirs: True
    - user: root
    - group: root
    - mode: 644
    - source: salt://freeipa/templates/resolv.conf.j2
    - template: jinja

install-freeipa-replica:
  cmd.run:
    - name: /opt/salt/scripts/freeipa_replica_install.sh && echo $(date +%Y-%m-%d:%H:%M:%S) >> /var/log/freeipa_install-executed
    - env:
        - FPW: {{salt['pillar.get']('freeipa:password')}}
        - DOMAIN: {{salt['pillar.get']('freeipa:domain')}}
        - REALM: {{salt['pillar.get']('freeipa:realm')}}
        - ADMIN_USER: {{salt['pillar.get']('freeipa:admin_user')}}
        - FREEIPA_TO_REPLICATE: {{salt['pillar.get']('freeipa:freeipa_to_replicate')}}
        - FREEIPA_TO_REPLICATE_IP: {{salt['pillar.get']('freeipa:freeipa_to_replicate_ip')}}
    - failhard: True
    - unless: test -f /var/log/freeipa_install-executed
    - require:
        - file: /opt/salt/scripts/freeipa_replica_install.sh
        - file: /opt/salt/scripts/freeipa_check_replication_cleanup.sh
        - file: /opt/salt/scripts/freeipa_replication_lib.sh
        - file: /opt/salt/scripts/freeipa_verify_replica_health.sh
        - file: /etc/resolv.conf.install
        - file: /opt/salt/scripts/initdnarange.py

# The replica must resolve through itself once installed, never through the seed alone. This also
# repairs replicas whose resolv.conf was left pointing at the seed by an earlier retry.
ensure-freeipa-replica-local-resolver:
  cmd.run:
    - name: /opt/salt/scripts/freeipa_ensure_local_resolver.sh
    - unless: /opt/salt/scripts/freeipa_ensure_local_resolver.sh --check
    - require:
        - cmd: install-freeipa-replica
        - file: /opt/salt/scripts/freeipa_ensure_local_resolver.sh
