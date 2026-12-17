{%- from 'cloudera/manager/settings.sls' import cloudera_manager with context %}

include:
  - postgresql.repo
  - cloudera.repo
  - cloudera.csd

stop-cloudera-scm-server-during-upgrade:
  service.dead:
    - name: cloudera-scm-server

{% set cm_version = salt['pillar.get']('cloudera-manager:repo:version') ~ '-' ~ salt['pillar.get']('cloudera-manager:repo:buildNumber') %}
{% set cm_package_release = cm_version + '.el' + grains['osmajorrelease'] | string %}

upgrade-cloudera-server:
  pkg.installed:
    - pkgs:
        - cloudera-manager-server: '{{ cm_package_release }}'
        - cloudera-manager-daemons: '{{ cm_package_release }}'
    - refresh: True
    - fromrepo: cloudera-manager-{{ cm_version }}
    - failhard: True
    - require:
        - sls: cloudera.repo
