{#-
  Manages the 389-ds directory server (ns-slapd) TLS configuration on :636 (LDAPS) and :389
  (STARTTLS) from the environment's encryption profile (freeipa:encryptionConfig). This is the
  same profile that drives the nginx front end (see salt/nginx/conf/ssl.conf), so the directory
  server follows the operator-selected profile instead of a hardcoded floor.

  Two branches, selected by freeipa:encryptionConfig:hardenDirectoryServer:

    harden (true -- an encryption profile CRN is set on the environment):
      Pin the directory server to the profile's TLS versions and approved cipher set. With the
      platform default profile (TLS 1.2 only) the directory server stays on TLS 1.2; selecting a
      TLS 1.3-only profile is what delivers the TLS 1.3-only posture.

    reset (false -- no profile / profile disabled):
      Restore the directory server to the factory TLS defaults (min TLS1.2, max TLS1.3, ciphers
      'default') so that disabling the profile reverts LDAPS symmetrically with nginx. The factory
      floor is NOT the default encryption profile's values (that profile is TLS 1.2 only -- applying
      it here would disable TLS 1.3 on the directory server fleet-wide), it is the real 389-ds install
      default. The onlyif guards undo ONLY what the harden branch can produce (sslVersionMin=TLS1.3,
      sslVersionMax=TLS1.2, or an nsSSL3Ciphers string starting with '-all'), so the reset is a
      genuine no-op on never-hardened nodes (fresh installs, upscaled replicas, repaired nodes)
      regardless of what `dsconf security get` prints for unset attributes -- it prints every mapped
      attribute, including unset ones as an empty value, so matching the factory floor directly is
      unreliable.

    neither branch runs when the hardenDirectoryServer pillar key is absent (stale/partial pillar),
    leaving the directory server untouched.

  Pillar (populated by FreeIpaEncryptionConfigView#toMap):
    freeipa:encryptionConfig:hardenDirectoryServer  bool -- select harden vs reset branch
    freeipa:encryptionConfig:dirsrvTlsMinVersion     e.g. "TLS1.2" / "TLS1.3"  (harden branch only)
    freeipa:encryptionConfig:dirsrvTlsMaxVersion     e.g. "TLS1.3"             (harden branch only)
    freeipa:encryptionConfig:dirsrvCipherSuites      comma-separated IANA cipher names (harden only)

  Runs in the provision highstate on every FreeIPA node (see top.sls). It is idempotent (unless:
  guards) and only restarts dirsrv when something actually changed.

  dsconf command forms (validated against the target 389-ds via `... -h`):
    - version:  dsconf INST security set --tls-protocol-min TLS1.3 --tls-protocol-max TLS1.3
                (writes sslVersionMin/sslVersionMax on cn=encryption,cn=config)
    - ciphers:  dsconf INST security ciphers set -- '<cipher-string>'
                <cipher-string> is the raw nsSSL3Ciphers syntax: a comma-separated list of cipher
                names each prefixed with + or -, optionally including +all/-all, or the keyword
                'default'. To pin an exclusive set we reset with -all then enable only the approved
                ciphers, e.g. '-all,+TLS_AES_128_GCM_SHA256,+TLS_AES_256_GCM_SHA384'. To revert we
                set the keyword 'default'. The '--' is required: the cipher-string may start with
                '-all', which argparse otherwise treats as an option flag.
    - restart:  dsctl INST restart  (NOT `dsconf INST restart` -- dsconf has no restart subcommand;
                start/stop/restart of the instance is dsctl's job).

-#}
{%- set os = salt['grains.get']('os') %}
{%- set osMajorRelease = salt['grains.get']('osmajorrelease') | int %}
{%- if os == 'RedHat' and (osMajorRelease == 8 or osMajorRelease == 9) %}
{%- set instance = '$(dsctl -l | head -n1)' %}
{%- set harden = salt['pillar.get']('freeipa:encryptionConfig:hardenDirectoryServer', None) %}

{%- if harden == True %}
{%- set tlsMin = salt['pillar.get']('freeipa:encryptionConfig:dirsrvTlsMinVersion') %}
{%- set tlsMax = salt['pillar.get']('freeipa:encryptionConfig:dirsrvTlsMaxVersion') %}
{%- set ciphers = salt['pillar.get']('freeipa:encryptionConfig:dirsrvCipherSuites') %}
{%- if ciphers %}
{#- Transform the plain IANA list into nsSSL3Ciphers +/- syntax: reset all, enable approved only. #}
{%- set cipherString = '-all,+' ~ (ciphers.split(',') | join(',+')) %}
{%- endif %}

{%- if tlsMin and tlsMax %}
harden_dirsrv_tls_version:
  cmd.run:
    - name: dsconf {{ instance }} security set --tls-protocol-min {{ tlsMin }} --tls-protocol-max {{ tlsMax }}
    - unless: >
        dsconf {{ instance }} security get | grep -iq 'sslversionmin:[[:space:]]*{{ tlsMin }}'
        && dsconf {{ instance }} security get | grep -iq 'sslversionmax:[[:space:]]*{{ tlsMax }}'
{%- endif %}

{%- if ciphers %}
restrict_dirsrv_ciphers:
  cmd.run:
    - name: dsconf {{ instance }} security ciphers set -- '{{ cipherString }}'
    {#- Compare the RUNNING effective cipher set, not the on-disk config: `security ciphers list
        --enabled` reports the running state, so a prior run that wrote the config but whose restart
        did not complete re-applies here (idempotent) and re-triggers the restart below, instead of
        going no-op because the config already matched (which would never self-heal a failed restart). #}
    - unless: >
        test "$(dsconf {{ instance }} security ciphers list --enabled 2>/dev/null | sort | tr '\n' ',')"
        = "$(echo '{{ ciphers }}' | tr ',' '\n' | sort | tr '\n' ',')"
{%- endif %}

{%- if (tlsMin and tlsMax) or ciphers %}
restart_dirsrv_after_tls_change:
  cmd.run:
    - name: dsctl {{ instance }} restart
    {#- Restart whenever a config-writing state above reported a change -- cn=encryption changes only
        take effect after a restart. Watching both states (not just the cipher set) means a
        version-only profile change, which writes sslVersionMin/Max but may leave the cipher set
        unchanged, still restarts. restrict_dirsrv_ciphers is gated on the RUNNING cipher set, so this
        also self-heals a prior cipher apply whose restart did not complete. #}
    - onchanges:
{%- if tlsMin and tlsMax %}
      - cmd: harden_dirsrv_tls_version
{%- endif %}
{%- if ciphers %}
      - cmd: restrict_dirsrv_ciphers
{%- endif %}
{%- endif %}

{%- elif harden == False %}
{#- Reset branch: no profile selected / profile disabled. Revert to the 389-ds factory TLS floor so
    LDAPS reverts symmetrically with nginx. The onlyif guards fire ONLY when the node carries a
    harden fingerprint, so the reset is a genuine no-op on never-hardened nodes. Matching the factory
    floor with `unless` would be unreliable: `dsconf security get` prints every mapped attribute
    (including unset sslVersionMin/Max/nsSSL3Ciphers as an empty value), and factory nodes may not
    store those attributes at all, so a factory-value `unless` would miss and run the reset + restart
    on every profile-less node. Harden can only leave sslVersionMin=TLS1.3 or sslVersionMax=TLS1.2
    (versions) and an nsSSL3Ciphers string starting with '-all' (ciphers); the onlyif checks exactly
    those. #}
reset_dirsrv_tls_version:
  cmd.run:
    - name: dsconf {{ instance }} security set --tls-protocol-min TLS1.2 --tls-protocol-max TLS1.3
    - onlyif: >
        dsconf {{ instance }} security get
        | grep -iqE 'sslversionmin:[[:space:]]*TLS1.3|sslversionmax:[[:space:]]*TLS1.2'

reset_dirsrv_ciphers:
  cmd.run:
    - name: dsconf {{ instance }} security ciphers set -- 'default'
    - onlyif: >
        dsconf {{ instance }} security get | grep -iqE 'nsSSL3Ciphers:[[:space:]]*-all'

restart_dirsrv_after_reset:
  cmd.run:
    - name: dsctl {{ instance }} restart
    - onchanges:
      - cmd: reset_dirsrv_tls_version
      - cmd: reset_dirsrv_ciphers
{%- endif %}
{%- endif %}
