{%- from 'cloudera/manager/settings.sls' import cloudera_manager with context %}

/opt/salt/scripts/check_kraft_acls.sh:
  file.managed:
    - source:
        - salt://kafka/scripts/check_kraft_acls.sh
    - makedirs: True
    - mode: 755

check_kraft_acls:
  cmd.run:
    - name: /opt/salt/scripts/check_kraft_acls.sh
    - env:
        - AUTO_TLS_ENABLED: "{{ 'true' if cloudera_manager.communication.autotls_enabled == True else 'false' }}"
    - failhard: True
    - require:
        - file: /opt/salt/scripts/check_kraft_acls.sh
