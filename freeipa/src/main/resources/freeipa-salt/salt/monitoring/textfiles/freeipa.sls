{#- FreeIPA images install cipa (checkipaconsistency) into a virtualenv, but without the OpenMetrics output that cipa.py needs. #}
{#- The fork with the "--output metrics" option is only applied over the stock 2.7.10 package, an already patched one is left untouched. #}
{%- set cipa_package_dir = salt['cmd.shell']('ls -d /opt/cipa_venv/lib/python3*/site-packages/checkipaconsistency 2>/dev/null | head -n1') %}
{%- if cipa_package_dir %}
patch_cipa_metrics_output:
  file.managed:
    - name: {{ cipa_package_dir }}/main.py
    - source: salt://monitoring/scripts/checkipaconsistency_main.py
    - user: "root"
    - group: "root"
    - mode: 644
    - onlyif: grep -q '"2.7.10"' {{ cipa_package_dir }}/__version__.py
    - unless: grep -q -- '--output' {{ cipa_package_dir }}/main.py
{%- endif %}

/var/lib/node_exporter/scripts/cipa.py:
  file.managed:
    - source: salt://monitoring/scripts/cipa.py
    - user: "root"
    - group: "root"
    - mode: 700

cipa_metrics_cron:
  cron.present:
    - name: /var/lib/node_exporter/scripts/cipa.py
    - user: root
    - minute: '*/10'
    - require:
        - file: /var/lib/node_exporter/scripts/cipa.py
