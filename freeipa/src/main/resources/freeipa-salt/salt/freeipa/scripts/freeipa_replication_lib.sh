#!/usr/bin/env bash
# ---------------------------------------------------------------------------
# freeipa_replication_lib.sh
#
# Helpers shared by the 389-ds replication scripts. Source it from a script in
# the same directory; it defines functions only and runs nothing.
# ---------------------------------------------------------------------------

# Read the replica entries (on stdin), as returned by
#   ldapsearch -LLL -o ldif-wrap=no ... -b "cn=mapping tree,cn=config" "(objectclass=nsds5replica)" \
#     nsDS5ReplicaRoot nsds50ruv [nsds5ReplicaCleanRUV nsds5ReplicaAbortCleanRUV]
# and print one \x1f-separated line per
#   LEFTOVER  <suffix> <replica id> <host>  RUV element naming a removed host
#   CLEANING  <suffix> <replica id>         nsds5ReplicaCleanRUV value
#   ABORTING  <suffix> <replica id>         nsds5ReplicaAbortCleanRUV value
#   UNREADABLE                              no replica entry, one without an RUV,
#                                           or one whose suffix is not readable
# (The first ':'-field of a clean value is the replica ID.)  One host can own
# several replica IDs, and they differ per suffix: every one is printed.
# Args: <removed hosts>  comma-separated FQDNs, matched case-insensitively.
removed_host_ruv_elements() {
  awk -v hosts="$1" '
    BEGIN {
      n = split(tolower(hosts), list, ",")
      for (i = 1; i <= n; i++) { h = list[i]; gsub(/^ +| +$/, "", h); if (h != "") removed[h] = 1 }
    }
    function flush(   i) {
      if (!in_entry) return
      if (!has_ruv || (suffix == "" && found > 0)) print "UNREADABLE"
      else for (i = 1; i <= found; i++) print kind[i] "\037" suffix "\037" item[i]
      in_entry = 0; has_ruv = 0; suffix = ""; found = 0
    }
    { key = tolower($1) }
    key == "dn:" || key == "dn::" { flush(); in_entry = 1; entries++ }
    key == "nsds5replicaroot:" { sub(/^[^:]+: /, ""); suffix = $0 }
    key == "nsds50ruv:" { has_ruv = 1 }
    key == "nsds50ruv:" && $2 == "{replica" && $4 ~ /^ldaps?:\/\// {
      host = tolower($4); sub(/^ldaps?:\/\//, "", host); sub(/}$/, "", host); sub(/:[0-9]+$/, "", host)
      if (host in removed) { found++; kind[found] = "LEFTOVER"; item[found] = $3 "\037" host }
    }
    key == "nsds5replicacleanruv:" || key == "nsds5replicaabortcleanruv:" {
      split($2, f, ":"); found++; item[found] = f[1]
      kind[found] = (key == "nsds5replicacleanruv:") ? "CLEANING" : "ABORTING"
    }
    END { flush(); if (!entries) print "UNREADABLE" }'
}
