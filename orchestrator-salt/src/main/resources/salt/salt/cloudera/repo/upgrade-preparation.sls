{% if grains['os_family'] == 'RedHat' %}

include:
  - pkg-mgr-proxy

{% set cm_version = salt['pillar.get']('cloudera-manager-upgrade-prepare:repo:version') + '-' + salt['pillar.get']('cloudera-manager-upgrade-prepare:repo:buildNumber') %}
{% set cm_repo_id = 'cloudera-manager-' + cm_version %}
{% set cm_base_url = salt['pillar.get']('cloudera-manager-upgrade-prepare:repo:baseUrl') %}
{% set cm_package_release = cm_version + '.el' + grains['osmajorrelease'] | string %}
{% set cm_repo_file_path = '/etc/yum.repos.d/' + cm_repo_id + '.repo' %}

{% if not salt['file.file_exists'](cm_repo_file_path) %}
remove_old_preparation_repo_files:
  cmd.run:
    - name: find /etc/yum.repos.d/ -type f -name "cloudera-manager-*.repo*" | xargs -I@ rm -f @

yum_cleanup_all_before_cm_package_download:
  cmd.run:
    - name: yum clean all
{%- endif %}

add-cluster-manager-repo:
  pkgrepo.managed:
    - humanname: Cloudera Manager {{ cm_version }}
    - name: {{ cm_repo_id }}
    - baseurl: {{ cm_base_url }}
    - gpgkey: {{ salt['pillar.get']('cloudera-manager-upgrade-prepare:repo:gpgKeyUrl') }}
    - gpgcheck: 1
{%- if salt['pillar.get']('cloudera-manager:paywall_username') and 'archive.cloudera.com' in cm_base_url%}
    - username: {{ salt['pillar.get']('cloudera-manager:paywall_username') }}
    - password: {{ salt['pillar.get']('cloudera-manager:paywall_password') }}
{%- endif %}

{%- if grains['osmajorrelease'] | int >= 8 %}
/opt/salt/scripts/cm_package_download_precheck.sh:
  file.managed:
    - makedirs: True
    - mode: 750
    - source: salt://cloudera/repo/scripts/cm_package_download_precheck.sh

check-cluster-manager-package-download-prerequisites:
  cmd.run:
    - name: /opt/salt/scripts/cm_package_download_precheck.sh "$CM_REPO_ID" "$CM_BASE_URL" "cloudera-manager-agent-$CM_PACKAGE_RELEASE" "cloudera-manager-server-$CM_PACKAGE_RELEASE" "cloudera-manager-daemons-$CM_PACKAGE_RELEASE"
    - env:
        - CM_REPO_ID: "{{ cm_repo_id }}"
        - CM_BASE_URL: "{{ cm_base_url }}"
        - CM_PACKAGE_RELEASE: "{{ cm_package_release }}"
    - failhard: True
    - require:
      - pkgrepo: add-cluster-manager-repo
      - file: /opt/salt/scripts/cm_package_download_precheck.sh
{%- endif %}

download-cluster-manager-packages:
  pkg.downloaded:
    - pkgs:
        - cloudera-manager-agent: '{{ cm_package_release }}'
        - cloudera-manager-server: '{{ cm_package_release }}'
        - cloudera-manager-daemons: '{{ cm_package_release }}'
    - fromrepo: {{ cm_repo_id }}
    - failhard: True

disable-cluster-manager-preparation-repo:
  file.replace:
    - name: {{ cm_repo_file_path }}
    - pattern: "enabled=1"
    - repl: "enabled=0"
    - require:
        - pkg: download-cluster-manager-packages

{% endif %}