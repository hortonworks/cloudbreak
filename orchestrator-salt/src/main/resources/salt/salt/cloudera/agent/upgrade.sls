{%- from 'cloudera/manager/settings.sls' import cloudera_manager with context %}

include:
  - postgresql.repo
  - cloudera.repo

stop-cloudera-scm-agent:
  service.dead:
    - name: cloudera-scm-agent

# .dont_delete files are created as part of the image burning process
# because the parcels that the image contains are not registered in CM
# when it starts for the first time and the scm-agent would just delete
# them. To prevent this deletion we create these files, but after the
# first start it can be deleted as they are registered at that point, but
# when we call the delete parcel API the scm-server doesn't delete them
# until these .dont_delete files are there.

remove_dont_delete_files:
  cmd.run:
    - name: find /opt/cloudera/ -name ".dont_delete" | xargs -I@ rm -f @

# The .flood directory is used by the torrent process, but not cleaned
# up when the parcel distriburion is done. This folder contains all the
# parcels that are distributed so it takes up lots of space on the disk
# unnecessarily.

remove_flood_files:
  file.directory:
    - name: /opt/cloudera/parcels/.flood/
    - user: cloudera-scm
    - group: cloudera-scm
    - dir_mode: 750
    - clean: True

# The parcel-repo folder contains the same parcels as the parcels folder
# along with the torrent file and the hash file. However, it is not used
# at all so during image creation we replace these files with a 0 byte file.
# Unfortunately, when the CM server downloads a new parcel it contains the
# full parcel file, again taking up too much space on the disk.
# The parcels of the upgrade target were already downloaded by the upgrade
# preparation and are distributed again after the CM upgrade, with floodix
# the CM server seeds them from parcel-repo, so these must be kept intact.
# A parcel file is named <name>-<version>-<distro>.parcel and the distro
# contains no '-', so the name and version are compared exactly after
# dropping the distro suffix.

{%- set parcels_to_keep = salt['pillar.get']('cloudera-manager:upgrade:parcels_to_keep', []) %}

empty_the_parcel_files_in_parcel_repo:
  cmd.run:
{%- if parcels_to_keep %}
    - name: find /opt/cloudera/parcel-repo -name "*.parcel" | while read file; do parcel="${file##*/}"; parcel="${parcel%.parcel}"; case " {{ parcels_to_keep | join(' ') }} " in *" ${parcel%-*} "*) ;; *) :>$file;; esac; done
{%- else %}
    - name: find /opt/cloudera/parcel-repo -name "*.parcel" | while read file; do :>$file; done
{%- endif %}

{% set cm_version = salt['pillar.get']('cloudera-manager:repo:version') ~ '-' ~ salt['pillar.get']('cloudera-manager:repo:buildNumber') %}
{% set cm_package_release = cm_version + '.el' + grains['osmajorrelease'] | string %}

upgrade-cloudera-agent:
  pkg.installed:
    - pkgs:
        - cloudera-manager-agent: '{{ cm_package_release }}'
        - cloudera-manager-daemons: '{{ cm_package_release }}'
    - refresh: True
    - fromrepo: cloudera-manager-{{ cm_version }}
    - failhard: True
    - require:
        - sls: cloudera.repo

{% if salt['pillar.get']('cloudera-manager:settings:deterministic_uid_gid') == True %}
inituids_dir_exists:
  file.directory:
    - name: /opt/cloudera/cm-agent/service/inituids
    - user: cloudera-scm
    - group: cloudera-scm
    - dir_mode: 750
    - makedirs: True

set_service_uids_migrate:
  cmd.run:
    - name: /opt/cloudera/cm-agent/service/inituids/set-service-uids.py -m -l DEBUG 2>&1 | tee -a /var/log/set-service-uids.log && [[ 0 -eq ${PIPESTATUS[0]} ]] && echo $(date +%Y-%m-%d:%H:%M:%S) >> /var/log/set-service-uids-executed || exit ${PIPESTATUS[0]}
    - cwd: /opt/cloudera/cm-agent/service/inituids
    - failhard: True
    - onlyif: test -f /opt/cloudera/cm-agent/service/inituids/set-service-uids.py
    - unless: test -f /var/log/set-service-uids-executed
    - require:
        - file: inituids_dir_exists
{% endif %}
