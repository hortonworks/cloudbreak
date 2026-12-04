/opt/salt/scripts/freeipa_replication_lib.sh:
  file.managed:
    - makedirs: True
    - user: root
    - group: root
    - mode: 700
    - source: salt://freeipa/scripts/freeipa_replication_lib.sh

/opt/salt/scripts/freeipa_remove_keepalive_entries.sh:
  file.managed:
    - makedirs: True
    - user: root
    - group: root
    - mode: 700
    - source: salt://freeipa/scripts/freeipa_remove_keepalive_entries.sh

remove_keepalive_entries:
  cmd.run:
    - name: /opt/salt/scripts/freeipa_remove_keepalive_entries.sh 2>&1 | tee -a /var/log/freeipa_keepalive_cleanup.log && exit ${PIPESTATUS[0]}
    - env:
        - REALM: "{{salt['pillar.get']('freeipa:realm')}}"
        - REMOVED_HOSTS: "{{salt['pillar.get']('freeipa:keepalive_cleanup:removed_hosts', '')}}"
        - DELETER: "{{salt['pillar.get']('freeipa:keepalive_cleanup:deleter', '')}}"
        - TIMEOUT_SECONDS: "{{salt['pillar.get']('freeipa:keepalive_cleanup:timeout_sec', 90)}}"
        - POLL_INTERVAL_SECONDS: "{{salt['pillar.get']('freeipa:keepalive_cleanup:interval_sec', 1)}}"
        - DELETE_CUTOFF_EPOCH: "{{salt['pillar.get']('freeipa:keepalive_cleanup:delete_cutoff_epoch', '')}}"
    - failhard: True
    - require:
        - file: /opt/salt/scripts/freeipa_replication_lib.sh
        - file: /opt/salt/scripts/freeipa_remove_keepalive_entries.sh
