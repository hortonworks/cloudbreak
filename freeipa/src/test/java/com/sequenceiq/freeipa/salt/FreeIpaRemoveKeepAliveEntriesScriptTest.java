package com.sequenceiq.freeipa.salt;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Executes freeipa_remove_keepalive_entries.sh with stubbed hostname/ldapsearch/ldapdelete/date/sleep/timeout commands.
 * The ldapsearch stub serves the replica RUV entries from a fixture file and answers the base search of a keep-alive entry
 * from the entry fixtures (exit code 32 when the entry is not there); the ldapdelete stub records every call and removes the
 * entry fixture. The script runs on the server named by the fixture "hostname" and the removed host is {@link #REMOVED_HOST}.
 * <p>
 * The script measures time with {@code date +%s}. The date stub prints a fake clock (the file "clock" of the fixture directory)
 * and the sleep stub advances that clock by the time it is asked to sleep, so a script run takes no real time.
 * <p>
 * The script prints its "TIMEOUT after" line to stderr only when it gives up on its own timeout.
 */
@EnabledOnOs(OS.LINUX)
class FreeIpaRemoveKeepAliveEntriesScriptTest {

    private static final Path SCRIPT = Path.of("src/main/resources/freeipa-salt/salt/freeipa/scripts/freeipa_remove_keepalive_entries.sh");

    private static final String DELETER_HOST = "ipaserver1.example.site";

    private static final String OTHER_HOST = "ipaserver3.example.site";

    private static final String REMOVED_HOST = "ipaserver2.example.site";

    private static final String SECOND_REMOVED_HOST = "ipaserver4.example.site";

    private static final String STUB_FIXTURES_ENV = "STUB_FIXTURES";

    private static final String REALM = "EXAMPLE.SITE";

    private static final String LDAPI_BIND = "-H ldapi://%2Frun%2Fslapd-EXAMPLE-SITE.socket -Q -Y EXTERNAL";

    private static final String IPA_SUFFIX = "dc=example,dc=site";

    private static final String CA_SUFFIX = "o=ipaca";

    private static final String IPA_KEEPALIVE_DN = "cn=repl keep alive 8," + IPA_SUFFIX;

    private static final String IPA_SECOND_KEEPALIVE_DN = "cn=repl keep alive 12," + IPA_SUFFIX;

    private static final String CA_KEEPALIVE_DN = "cn=repl keep alive 9," + CA_SUFFIX;

    private static final List<String> REMOVED_HOST_DNS = List.of(IPA_KEEPALIVE_DN, IPA_SECOND_KEEPALIVE_DN, CA_KEEPALIVE_DN);

    // the epoch seconds the date stub prints when the fake clock is 0
    private static final long START_EPOCH = 1_700_000_000L;

    private static final String MARKER = "TIMEOUT after";

    private static final String NOTHING_TO_REMOVE = "no keep-alive entry to remove";

    // The stubs use shell builtins only (read, printf, test) where they can.
    private static final String STUB_HOSTNAME = """
            #!/bin/bash
            if [ -e "$STUB_FIXTURES/hostname.fail" ]; then
                echo "hostname: Name or service not known" >&2
                exit 1
            fi
            read -r name < "$STUB_FIXTURES/hostname"
            echo "$name"
            """;

    /**
     * Serves the replica entries (ruv.ldif; ruv.[n].ldif and ruv.[n].rc replace the output and exit code of the n-th RUV search,
     * ruv.rc the exit code of every other one). A base search of any other DN exits with 32 unless the fixture
     * entry.[DN with every character but letters and digits replaced by _] exists and its content (a number of seconds on the
     * fake clock, or "inf") is still in the future; it then prints the entry.
     * The fixture ldap.advance makes every call take that many seconds on the fake clock, but never more than the timeout the call
     * runs under (the timeout stub leaves it in op.timeout); the RUV searches exit with 255 while the clock is below ruv.fail.until.
     */
    private static final String STUB_LDAPSEARCH = """
            #!/bin/bash
            F="$STUB_FIXTURES"
            echo "$*" >> "$F/argv.ldapsearch.log"
            scope=""
            base=""
            filter=""
            while [ $# -gt 0 ]; do
                case "$1" in
                    -H|-o|-Y) shift 2;;
                    -b) base="$2"; shift 2;;
                    -s) scope="$2"; shift 2;;
                    -*) shift;;
                    *) if [ -z "$filter" ]; then filter="$1"; fi; shift;;
                esac
            done
            echo "$base|$scope|$filter" >> "$F/ldapsearch.log"
            emit() {
                local l
                while IFS= read -r l || [ -n "$l" ]; do printf '%s\\n' "$l"; done < "$1"
            }
            read -r now < "$F/clock"
            rc=0
            if [ "$base" = "cn=mapping tree,cn=config" ]; then
                n=0
                if [ -f "$F/ruv.count" ]; then
                    read -r n < "$F/ruv.count"
                fi
                n=$(( n + 1 ))
                echo "$n" > "$F/ruv.count"
                if [ -f "$F/ruv.$n.ldif" ] || [ -f "$F/ruv.$n.rc" ]; then
                    if [ -f "$F/ruv.$n.ldif" ]; then
                        emit "$F/ruv.$n.ldif"
                    fi
                    if [ -f "$F/ruv.$n.rc" ]; then
                        read -r rc < "$F/ruv.$n.rc"
                    fi
                else
                    if [ -f "$F/ruv.ldif" ]; then
                        emit "$F/ruv.ldif"
                    fi
                    if [ -f "$F/ruv.rc" ]; then
                        read -r rc < "$F/ruv.rc"
                    fi
                fi
                if [ -f "$F/ruv.fail.until" ]; then
                    read -r fail_until < "$F/ruv.fail.until"
                    if [ "$now" -lt "$fail_until" ]; then
                        rc=255
                    fi
                fi
            else
                entry="$F/entry.${base//[^A-Za-z0-9]/_}"
                rc=32
                if [ -f "$entry" ]; then
                    read -r until < "$entry"
                    if [ "$until" = "inf" ] || [ "$now" -lt "$until" ]; then
                        rc=0
                        printf 'dn: %s\\n\\n' "$base"
                    fi
                fi
            fi
            if [ -f "$F/ldap.advance" ]; then
                read -r by < "$F/ldap.advance"
                read -r cap < "$F/op.timeout"
                if [ "$cap" -lt "$by" ]; then
                    by="$cap"
                fi
                echo $(( now + by )) > "$F/clock"
            fi
            exit "$rc"
            """;

    /**
     * Records the DN of every call. The exit code is delete.[n].rc for the n-th call, else delete.rc, else 0. Unless the
     * fixture delete.noop exists, the entry is gone after a delete that exited with 0 or 32. The clock of every call is recorded
     * in ldapdelete.clock.log; ldap.advance applies as for ldapsearch.
     */
    private static final String STUB_LDAPDELETE = """
            #!/bin/bash
            F="$STUB_FIXTURES"
            echo "$*" >> "$F/argv.ldapdelete.log"
            dn="${@: -1}"
            echo "$dn" >> "$F/ldapdelete.log"
            read -r now < "$F/clock"
            echo "$now" >> "$F/ldapdelete.clock.log"
            n=0
            if [ -f "$F/delete.count" ]; then
                read -r n < "$F/delete.count"
            fi
            n=$(( n + 1 ))
            echo "$n" > "$F/delete.count"
            rc=0
            if [ -f "$F/delete.$n.rc" ]; then
                read -r rc < "$F/delete.$n.rc"
            elif [ -f "$F/delete.rc" ]; then
                read -r rc < "$F/delete.rc"
            fi
            if [ "$rc" -ne 0 ] && [ "$rc" -ne 32 ]; then
                echo "ldap_delete: Operations error (1)" >&2
            elif [ ! -e "$F/delete.noop" ]; then
                rm -f "$F/entry.${dn//[^A-Za-z0-9]/_}"
            fi
            if [ -f "$F/ldap.advance" ]; then
                read -r by < "$F/ldap.advance"
                read -r cap < "$F/op.timeout"
                if [ "$cap" -lt "$by" ]; then
                    by="$cap"
                fi
                echo $(( now + by )) > "$F/clock"
            fi
            exit "$rc"
            """;

    private static final String STUB_DATE = """
            #!/bin/bash
            if [ "$1" != "+%s" ]; then
                exec /bin/date "$@"
            fi
            read -r now < "$STUB_FIXTURES/clock"
            echo $(( 1700000000 + now ))
            """;

    private static final String STUB_SLEEP = """
            #!/bin/bash
            read -r now < "$STUB_FIXTURES/clock"
            echo $(( now + $1 )) > "$STUB_FIXTURES/clock"
            """;

    /**
     * Logs "-k 5 T", keeps T in op.timeout and runs the command.
     */
    private static final String STUB_TIMEOUT = """
            #!/bin/bash
            echo "$1 $2 $3" >> "$STUB_FIXTURES/timeout.log"
            echo "$3" > "$STUB_FIXTURES/op.timeout"
            shift 3
            exec "$@"
            """;

    @TempDir
    Path binDir;

    @TempDir
    Path fixtureDir;

    @BeforeEach
    void setUp() throws IOException {
        writeStub("hostname", STUB_HOSTNAME);
        writeStub("ldapsearch", STUB_LDAPSEARCH);
        writeStub("ldapdelete", STUB_LDAPDELETE);
        writeStub("date", STUB_DATE);
        writeStub("sleep", STUB_SLEEP);
        writeStub("timeout", STUB_TIMEOUT);
        writeFixture("clock", "0");
        writeFixture("hostname", DELETER_HOST);
        writeRuv(
                replicaEntry(IPA_SUFFIX, element(5, DELETER_HOST), element(6, OTHER_HOST), element(8, REMOVED_HOST), element(12, REMOVED_HOST)),
                replicaEntry(CA_SUFFIX, element(5, DELETER_HOST), element(6, OTHER_HOST), element(9, REMOVED_HOST)));
    }

    @Test
    void testEmptyRemovedHostsThenSuccessWithoutQueryingLdap() throws Exception {
        ScriptResult result = runScript(Map.of("REMOVED_HOSTS", ""));

        assertThat(result.exitCode()).isZero();
        assertThat(result.stdout()).contains(NOTHING_TO_REMOVE);
        assertThat(fixtureDir.resolve("ldapsearch.log")).doesNotExist();
        assertThat(fixtureDir.resolve("ldapdelete.log")).doesNotExist();
    }

    @Test
    void testMissingDeleterThenUsageError() throws Exception {
        ScriptResult result = runScript(Map.of(), "DELETER");

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(result.stderr()).contains("DELETER is required");
        assertThat(fixtureDir.resolve("ldapsearch.log")).doesNotExist();
    }

    @Test
    void testEmptyDeleterThenUsageError() throws Exception {
        ScriptResult result = runScript(Map.of("DELETER", ""));

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(result.stderr()).contains("DELETER is required");
    }

    @Test
    void testRemovedHostWithoutReplicaIdThenSuccessWithoutDeleting() throws Exception {
        ScriptResult result = runScript(Map.of("REMOVED_HOSTS", "unknown.example.site"));

        assertThat(result.exitCode()).isZero();
        assertThat(result.stdout()).contains(NOTHING_TO_REMOVE);
        assertThat(fixtureDir.resolve("ldapdelete.log")).doesNotExist();
        assertThat(ldapSearchLog()).hasSize(1);
        assertNoMarker(result);
    }

    @Test
    void testDeleterDeletesTheEntriesOfEverySuffixAndEveryReplicaIdOfTheRemovedHost() throws Exception {
        writeEntries("inf", REMOVED_HOST_DNS);

        ScriptResult result = runScript();

        assertThat(result.exitCode()).isZero();
        assertThat(result.stdout()).contains("SUCCESS");
        assertThat(ldapDeletes()).containsExactlyInAnyOrderElementsOf(REMOVED_HOST_DNS);
        assertThat(result.stdout()).contains("replica ID 8", "replica ID 12", "replica ID 9");
        assertNoMarker(result);
    }

    @Test
    void testOnlyTheKeepAliveEntriesOfTheRemovedHostsAreDeleted() throws Exception {
        writeRuv(
                replicaEntry(IPA_SUFFIX, element(5, DELETER_HOST), element(6, OTHER_HOST), element(8, REMOVED_HOST), element(14, SECOND_REMOVED_HOST)),
                replicaEntry(CA_SUFFIX, element(5, DELETER_HOST), element(6, OTHER_HOST), element(9, REMOVED_HOST)));
        writeEntries("inf", List.of(IPA_KEEPALIVE_DN, CA_KEEPALIVE_DN));

        ScriptResult result = runScript();

        assertThat(result.exitCode()).isZero();
        assertThat(ldapDeletes()).containsExactlyInAnyOrder(IPA_KEEPALIVE_DN, CA_KEEPALIVE_DN);
    }

    @Test
    void testMoreRemovedHostsThenEveryOneIsDeletedAndHostMatchingIsCaseInsensitive() throws Exception {
        writeRuv(
                replicaEntry(IPA_SUFFIX, element(5, DELETER_HOST), element(8, REMOVED_HOST), element(14, SECOND_REMOVED_HOST)),
                replicaEntry(CA_SUFFIX, element(5, DELETER_HOST), element(9, REMOVED_HOST)));
        List<String> dns = List.of(IPA_KEEPALIVE_DN, "cn=repl keep alive 14," + IPA_SUFFIX, CA_KEEPALIVE_DN);
        writeEntries("inf", dns);

        ScriptResult result = runScript(Map.of("REMOVED_HOSTS", REMOVED_HOST.toUpperCase() + ", " + SECOND_REMOVED_HOST));

        assertThat(result.exitCode()).isZero();
        assertThat(ldapDeletes()).containsExactlyInAnyOrderElementsOf(dns);
    }

    @Test
    void testDeleterUsesTheLdapiBindOfTheRealm() throws Exception {
        writeEntries("inf", REMOVED_HOST_DNS);

        runScript();

        assertThat(argvLog("ldapdelete")).hasSize(3).allSatisfy(line -> assertThat(line).startsWith(LDAPI_BIND + " cn=repl keep alive "));
        assertThat(argvLog("ldapsearch")).isNotEmpty().allSatisfy(line -> assertThat(line).contains(LDAPI_BIND));
        assertThat(timeoutLog()).isNotEmpty().allSatisfy(line -> assertThat(line).isEqualTo("-k 5 10"));
    }

    @Test
    void testKeepAliveEntryIsReadWithABaseSearchForLdapSubentries() throws Exception {
        writeEntries("inf", REMOVED_HOST_DNS);

        runScript();

        assertThat(ldapSearchLog()).contains(
                "cn=mapping tree,cn=config|" + "|(objectclass=nsds5replica)",
                IPA_KEEPALIVE_DN + "|base|(objectclass=ldapsubentry)",
                CA_KEEPALIVE_DN + "|base|(objectclass=ldapsubentry)");
    }

    @Test
    void testDeleteReturningNoSuchObjectCountsAsDeleted() throws Exception {
        writeEntries("inf", REMOVED_HOST_DNS);
        writeFixture("delete.rc", "32");

        ScriptResult result = runScript();

        assertThat(result.exitCode()).isZero();
        assertThat(result.stdout()).contains("SUCCESS").doesNotContain("Waiting");
        assertThat(ldapDeletes()).containsExactlyInAnyOrderElementsOf(REMOVED_HOST_DNS);
    }

    @Test
    void testDeleteThatIsNotYetVisibleIsNotRepeatedWhileTheEntryIsStillThere() throws Exception {
        // the delete succeeded but the entry is still read for a while; a second delete would add a second delete CSN
        writeEntries("3", REMOVED_HOST_DNS);
        writeFixture("delete.noop", "");

        ScriptResult result = runScript();

        assertThat(result.exitCode()).isZero();
        assertThat(ldapDeletes()).containsExactlyInAnyOrderElementsOf(REMOVED_HOST_DNS);
        assertThat(result.stdout()).contains("Waiting for the keep-alive entries").contains("SUCCESS");
    }

    @Test
    void testDeleterMatchIsCaseInsensitive() throws Exception {
        writeFixture("hostname", "IPAServer1.Example.SITE");
        writeEntries("inf", REMOVED_HOST_DNS);

        ScriptResult result = runScript(Map.of("DELETER", "ipaserver1.EXAMPLE.site"));

        assertThat(result.exitCode()).isZero();
        assertThat(ldapDeletes()).containsExactlyInAnyOrderElementsOf(REMOVED_HOST_DNS);
    }

    @Test
    void testNonDeleterNeverDeletesAndSucceedsOnceTheEntriesAreGone() throws Exception {
        writeFixture("hostname", OTHER_HOST);
        writeEntries("3", REMOVED_HOST_DNS);

        ScriptResult result = runScript();

        assertThat(result.exitCode()).isZero();
        assertThat(result.stdout()).contains("Waiting for the keep-alive entries").contains("SUCCESS");
        assertThat(fixtureDir.resolve("ldapdelete.log")).doesNotExist();
        assertThat(ldapSearchLog()).contains(
                IPA_KEEPALIVE_DN + "|base|(objectclass=ldapsubentry)",
                IPA_SECOND_KEEPALIVE_DN + "|base|(objectclass=ldapsubentry)",
                CA_KEEPALIVE_DN + "|base|(objectclass=ldapsubentry)");
        assertNoMarker(result);
    }

    @Test
    void testNonDeleterSucceedsAtOnceWhenTheEntriesAreAlreadyGone() throws Exception {
        writeFixture("hostname", OTHER_HOST);

        ScriptResult result = runScript();

        assertThat(result.exitCode()).isZero();
        assertThat(result.stdout()).contains("SUCCESS").doesNotContain("Waiting");
        assertThat(fixtureDir.resolve("ldapdelete.log")).doesNotExist();
    }

    @Test
    void testEntriesNeverGoAwayThenTimeoutExitCodeAndStderrNamesTheEntries() throws Exception {
        writeFixture("hostname", OTHER_HOST);
        writeEntries("inf", REMOVED_HOST_DNS);

        ScriptResult result = runScript(Map.of("TIMEOUT_SECONDS", "5", "POLL_INTERVAL_SECONDS", "1"));

        assertThat(result.exitCode()).isEqualTo(2);
        assertThat(result.stderr()).contains(MARKER + " 5s");
        assertThat(result.stderr()).contains(REMOVED_HOST_DNS);
        assertThat(result.stdout()).doesNotContain("SUCCESS");
        assertThat(fixtureDir.resolve("ldapdelete.log")).doesNotExist();
    }

    @Test
    void testDeletedEntriesThatReappearInTheReadThenDeleterTimesOutAndDeletesOnlyOnce() throws Exception {
        writeEntries("inf", REMOVED_HOST_DNS);
        writeFixture("delete.noop", "");

        ScriptResult result = runScript(Map.of("TIMEOUT_SECONDS", "5", "POLL_INTERVAL_SECONDS", "1"));

        assertThat(result.exitCode()).isEqualTo(2);
        assertThat(result.stderr()).contains(MARKER).contains(REMOVED_HOST_DNS);
        assertThat(ldapDeletes()).containsExactlyInAnyOrderElementsOf(REMOVED_HOST_DNS);
    }

    @Test
    void testUnreadableRuvOnTheFirstReadThenItIsReadAgainAndTheEntriesAreDeleted() throws Exception {
        writeEntries("inf", REMOVED_HOST_DNS);
        writeFixture("ruv.1.ldif", "ldap_sasl_interactive_bind: Can't contact LDAP server (-1)\n");
        writeFixture("ruv.1.rc", "255");

        ScriptResult result = runScript();

        assertThat(result.exitCode()).isZero();
        assertThat(result.stdout()).contains("Reading the replica RUVs failed with exit code 255").contains("SUCCESS");
        assertThat(ldapDeletes()).containsExactlyInAnyOrderElementsOf(REMOVED_HOST_DNS);
    }

    @Test
    void testRuvNeverReadableThenTimeout() throws Exception {
        writeFixture("ruv.rc", "255");

        ScriptResult result = runScript(Map.of("TIMEOUT_SECONDS", "5", "POLL_INTERVAL_SECONDS", "1"));

        assertThat(result.exitCode()).isEqualTo(2);
        assertThat(result.stderr()).contains(MARKER).contains("could not be read");
        assertThat(fixtureDir.resolve("ldapdelete.log")).doesNotExist();
    }

    @Test
    void testFailedDeleteIsRetriedOnTheNextPoll() throws Exception {
        writeEntries("inf", REMOVED_HOST_DNS);
        writeFixture("delete.1.rc", "1");

        ScriptResult result = runScript();

        assertThat(result.exitCode()).isZero();
        assertThat(result.stdout()).contains("ldapdelete '" + ldapDeletes().get(0) + "' returned 1").contains("SUCCESS");
        List<String> deletes = ldapDeletes();
        // the three entries once, and the one whose first delete failed a second time
        assertThat(deletes).hasSize(4);
        assertThat(deletes.get(0)).isEqualTo(deletes.get(3));
        assertThat(deletes).containsAll(REMOVED_HOST_DNS);
    }

    @Test
    void testHostnameCommandFailsThenExitCodeOneWithoutDeleting() throws Exception {
        writeEntries("inf", REMOVED_HOST_DNS);
        writeFixture("hostname.fail", "");

        ScriptResult result = runScript();

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(result.stderr()).contains("Cannot determine the FQDN");
        assertThat(fixtureDir.resolve("ldapdelete.log")).doesNotExist();
        assertThat(fixtureDir.resolve("ldapsearch.log")).doesNotExist();
    }

    @Test
    void testHostnameIsEmptyThenExitCodeOneWithoutDeleting() throws Exception {
        writeEntries("inf", REMOVED_HOST_DNS);
        writeFixture("hostname", "");

        ScriptResult result = runScript();

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(result.stderr()).contains("Cannot determine the FQDN");
        assertThat(fixtureDir.resolve("ldapdelete.log")).doesNotExist();
    }

    @Test
    void testSlowLdapThenNoDeleteStartsAtOrAfterTheTimeoutAndTheScriptEndsBeforeTheHardDeadline() throws Exception {
        writeEntries("inf", REMOVED_HOST_DNS);
        // every LDAP call takes 10s (at most its timeout), the RUV read fails until t=33: the reads end at 43, the read of the first
        // entry at 53, its delete runs under a timeout of 60 - 53 = 7s and ends at 60, so no further delete starts
        writeFixture("ldap.advance", "10");
        writeFixture("ruv.fail.until", "33");

        ScriptResult result = runScript(Map.of("TIMEOUT_SECONDS", "60", "POLL_INTERVAL_SECONDS", "1", "LDAP_OP_TIMEOUT_SECONDS", "10"));

        assertThat(result.exitCode()).isEqualTo(2);
        // the first entry was deleted in time, the other two are named as still present
        assertThat(result.stderr()).contains(MARKER).contains(IPA_SECOND_KEEPALIVE_DN, CA_KEEPALIVE_DN).doesNotContain("keep alive 8,");
        List<Integer> deleteClocks = Files.readAllLines(fixtureDir.resolve("ldapdelete.clock.log")).stream().map(Integer::valueOf).toList();
        assertThat(deleteClocks).isNotEmpty().allSatisfy(clock -> assertThat(clock).isLessThan(60));
        assertThat(ldapDeletes()).hasSameSizeAs(deleteClocks).doesNotHaveDuplicates();
        assertThat(result.stdout()).contains("Not deleting '").contains("the delete deadline is reached");
        // the script ends within TIMEOUT_SECONDS + LDAP_OP_TIMEOUT_SECONDS + 5s
        int endClock = Integer.parseInt(Files.readString(fixtureDir.resolve("clock"), StandardCharsets.UTF_8).trim());
        assertThat(endClock).isLessThanOrEqualTo(60 + 10 + 5);
        // near the deadline the calls are cut short: the delete started at 53 runs under 60 - 53 = 7s
        List<Integer> timeouts = timeoutLog().stream().map(line -> Integer.valueOf(line.split(" ")[2])).toList();
        assertThat(timeouts).allSatisfy(timeout -> assertThat(timeout).isBetween(1, 10));
        assertThat(timeouts).contains(7);
    }

    @Test
    void testSlowLdapAndRuvNeverReadableThenNoReadStartsPastTheHardDeadline() throws Exception {
        writeFixture("ldap.advance", "10");
        writeFixture("ruv.fail.until", "1000");

        ScriptResult result = runScript(Map.of("TIMEOUT_SECONDS", "60", "POLL_INTERVAL_SECONDS", "1", "LDAP_OP_TIMEOUT_SECONDS", "10"));

        assertThat(result.exitCode()).isEqualTo(2);
        assertThat(result.stderr()).contains(MARKER);
        assertThat(fixtureDir.resolve("ldapdelete.log")).doesNotExist();
        int endClock = Integer.parseInt(Files.readString(fixtureDir.resolve("clock"), StandardCharsets.UTF_8).trim());
        assertThat(endClock).isLessThanOrEqualTo(60 + 10 + 5);
    }

    @Test
    void testDeleteCutoffBeforeTheTimeoutThenNoDeleteStartsAtOrAfterTheCutoff() throws Exception {
        writeEntries("inf", REMOVED_HOST_DNS);
        // every LDAP call takes 2s: the RUV read ends at 2, the read of the first entry at 4, its delete runs at 4 under a timeout of
        // 5 - 4 = 1s and ends at 5; the delete of the next entry would start after the cutoff and is refused
        writeFixture("ldap.advance", "2");

        ScriptResult result = runScript(Map.of("TIMEOUT_SECONDS", "60", "DELETE_CUTOFF_EPOCH", String.valueOf(START_EPOCH + 5)));

        assertThat(result.exitCode()).isEqualTo(2);
        List<Integer> deleteClocks = Files.readAllLines(fixtureDir.resolve("ldapdelete.clock.log")).stream().map(Integer::valueOf).toList();
        assertThat(deleteClocks).isNotEmpty().allSatisfy(clock -> assertThat(clock).isLessThan(5));
        assertThat(ldapDeletes()).hasSameSizeAs(deleteClocks).doesNotHaveDuplicates();
        assertThat(result.stdout())
                .contains("The delete cutoff (epoch " + (START_EPOCH + 5) + ") is 5s after the start")
                .contains("Not deleting '")
                .contains("the delete deadline is reached")
                .doesNotContain("the timeout is reached");
        // the entries that were not deleted in time are named as still present
        assertThat(result.stderr()).contains(MARKER).contains(IPA_SECOND_KEEPALIVE_DN, CA_KEEPALIVE_DN);
        assertThat(timeoutLog().stream().map(line -> Integer.valueOf(line.split(" ")[2])).toList()).contains(1);
    }

    @Test
    void testDeleteCutoffAlreadyPastAtTheStartThenNothingIsDeleted() throws Exception {
        writeEntries("inf", REMOVED_HOST_DNS);

        ScriptResult result = runScript(Map.of("TIMEOUT_SECONDS", "5", "DELETE_CUTOFF_EPOCH", String.valueOf(START_EPOCH - 10)));

        assertThat(result.exitCode()).isEqualTo(2);
        assertThat(fixtureDir.resolve("ldapdelete.log")).doesNotExist();
        assertThat(result.stdout()).contains("The delete cutoff (epoch " + (START_EPOCH - 10) + ")").contains("the delete deadline is reached");
        assertThat(result.stderr()).contains(MARKER).contains(REMOVED_HOST_DNS);
    }

    @Test
    void testDeleteCutoffAfterTheTimeoutHasNoEffect() throws Exception {
        writeEntries("inf", REMOVED_HOST_DNS);

        ScriptResult result = runScript(Map.of("TIMEOUT_SECONDS", "60", "DELETE_CUTOFF_EPOCH", String.valueOf(START_EPOCH + 1000)));

        assertThat(result.exitCode()).isZero();
        assertThat(result.stdout()).contains("SUCCESS").doesNotContain("The delete cutoff");
        assertThat(ldapDeletes()).containsExactlyInAnyOrderElementsOf(REMOVED_HOST_DNS);
    }

    @Test
    void testEmptyDeleteCutoffHasNoEffect() throws Exception {
        writeEntries("inf", REMOVED_HOST_DNS);

        ScriptResult result = runScript(Map.of("DELETE_CUTOFF_EPOCH", ""));

        assertThat(result.exitCode()).isZero();
        assertThat(ldapDeletes()).containsExactlyInAnyOrderElementsOf(REMOVED_HOST_DNS);
    }

    @ParameterizedTest
    @CsvSource({
            "TIMEOUT_SECONDS,abc",
            "TIMEOUT_SECONDS,0",
            "TIMEOUT_SECONDS,-5",
            "TIMEOUT_SECONDS,1.5",
            "POLL_INTERVAL_SECONDS,abc",
            "POLL_INTERVAL_SECONDS,0",
            "LDAP_OP_TIMEOUT_SECONDS,abc",
            "LDAP_OP_TIMEOUT_SECONDS,0"})
    void testSettingThatIsNotAPositiveIntegerThenExitCodeOne(String setting, String value) throws Exception {
        writeEntries("inf", REMOVED_HOST_DNS);

        ScriptResult result = runScript(Map.of(setting, value));

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(result.stderr()).contains(setting + " must be a positive integer");
        assertNothingQueriedOrDeleted();
    }

    @ParameterizedTest
    @CsvSource({"soon", "-1", "17e8", "1700000000.5"})
    void testNonNumericDeleteCutoffThenExitCodeOne(String cutoff) throws Exception {
        writeEntries("inf", REMOVED_HOST_DNS);

        ScriptResult result = runScript(Map.of("DELETE_CUTOFF_EPOCH", cutoff));

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(result.stderr()).contains("DELETE_CUTOFF_EPOCH must be epoch seconds");
        assertNothingQueriedOrDeleted();
    }

    @Test
    void testLargePollIntervalThenTheSleepIsCappedAtTheTimeout() throws Exception {
        writeFixture("hostname", OTHER_HOST);
        writeEntries("inf", REMOVED_HOST_DNS);

        ScriptResult result = runScript(Map.of("TIMEOUT_SECONDS", "5", "POLL_INTERVAL_SECONDS", "1000"));

        assertThat(result.exitCode()).isEqualTo(2);
        assertThat(result.stderr()).contains(MARKER + " 5s");
        // the fake clock never jumped by the poll interval: the one sleep went up to the timeout only
        assertThat(endClock()).isEqualTo(5);
    }

    @Test
    void testLargePollIntervalAndUnreadableRuvThenTheSleepIsCappedAtTheTimeout() throws Exception {
        writeFixture("ruv.rc", "255");

        ScriptResult result = runScript(Map.of("TIMEOUT_SECONDS", "5", "POLL_INTERVAL_SECONDS", "1000"));

        assertThat(result.exitCode()).isEqualTo(2);
        assertThat(result.stderr()).contains(MARKER).contains("could not be read");
        assertThat(endClock()).isEqualTo(5);
    }

    @Test
    void testRuvParserFailsThenTheRuvsCountAsUnreadableAndNothingIsDeleted() throws Exception {
        writeEntries("inf", REMOVED_HOST_DNS);
        // the only awk call of the script is the RUV parsing in the shared library
        writeStub("awk", """
                #!/bin/bash
                echo "awk: simulated failure" >&2
                exit 1
                """);

        ScriptResult result = runScript(Map.of("TIMEOUT_SECONDS", "5", "POLL_INTERVAL_SECONDS", "1"));

        assertThat(result.exitCode()).isEqualTo(2);
        assertThat(result.stdout()).contains("Parsing the replica RUVs failed").doesNotContain(NOTHING_TO_REMOVE);
        assertThat(result.stderr()).contains(MARKER).contains("could not be read");
        assertThat(fixtureDir.resolve("ldapdelete.log")).doesNotExist();
    }

    @Test
    void testRunWithARelativePathFromTheScriptDirectorySourcesTheLibrary() throws Exception {
        writeEntries("inf", REMOVED_HOST_DNS);

        ScriptResult result = runScript(SCRIPT.getFileName().toString(), SCRIPT.toAbsolutePath().getParent().toFile(), Map.of());

        assertThat(result.exitCode()).isZero();
        assertThat(result.stdout()).contains("SUCCESS");
        assertThat(ldapDeletes()).containsExactlyInAnyOrderElementsOf(REMOVED_HOST_DNS);
    }

    // ---------------------------------------------------------------- helpers

    private static String element(int replicaId, String host) {
        return "{replica " + replicaId + " ldap://" + host + ":389} 6b0f8bb3000000080000 6b0fa0b5000000080000";
    }

    private static String replicaEntry(String suffix, String... ruvElements) {
        String escapedSuffix = suffix.replace("=", "\\3D").replace(",", "\\2C");
        StringBuilder entry = new StringBuilder();
        entry.append("dn: cn=replica,cn=").append(escapedSuffix).append(",cn=mapping tree,cn=config\n");
        entry.append("nsDS5ReplicaRoot: ").append(suffix).append('\n');
        entry.append("nsds50ruv: {replicageneration} 6b0f8bb2000000040000\n");
        for (String ruvElement : ruvElements) {
            entry.append("nsds50ruv: ").append(ruvElement).append('\n');
        }
        return entry.append('\n').toString();
    }

    private void writeRuv(String... replicaEntries) throws IOException {
        writeFixture("ruv.ldif", String.join("", replicaEntries));
    }

    /**
     * The entries are served by the ldapsearch stub until the fake clock reaches {@code until} seconds ("inf": forever).
     */
    private void writeEntries(String until, List<String> dns) throws IOException {
        for (String dn : dns) {
            writeFixture("entry." + dn.replaceAll("[^A-Za-z0-9]", "_"), until);
        }
    }

    private void assertNothingQueriedOrDeleted() {
        assertThat(fixtureDir.resolve("ldapsearch.log")).doesNotExist();
        assertThat(fixtureDir.resolve("ldapdelete.log")).doesNotExist();
    }

    private int endClock() throws IOException {
        return Integer.parseInt(Files.readString(fixtureDir.resolve("clock"), StandardCharsets.UTF_8).trim());
    }

    private void assertNoMarker(ScriptResult result) {
        assertThat(result.stderr()).doesNotContain(MARKER);
        assertThat(result.stdout()).doesNotContain(MARKER);
    }

    private List<String> ldapDeletes() throws IOException {
        return Files.readAllLines(fixtureDir.resolve("ldapdelete.log"));
    }

    private List<String> ldapSearchLog() throws IOException {
        return Files.readAllLines(fixtureDir.resolve("ldapsearch.log"));
    }

    /**
     * The arguments of every call of the stub (ldapsearch, ldapdelete), one line per call, separated by single spaces.
     */
    private List<String> argvLog(String command) throws IOException {
        return Files.readAllLines(fixtureDir.resolve("argv." + command + ".log"));
    }

    private List<String> timeoutLog() throws IOException {
        return Files.readAllLines(fixtureDir.resolve("timeout.log"));
    }

    private ScriptResult runScript() throws IOException, InterruptedException {
        return runScript(Map.of());
    }

    private ScriptResult runScript(Map<String, String> extraEnv, String... unsetVariables) throws IOException, InterruptedException {
        return runScript(SCRIPT.toAbsolutePath().toString(), null, extraEnv, unsetVariables);
    }

    private ScriptResult runScript(String scriptArgument, File workingDirectory, Map<String, String> extraEnv, String... unsetVariables)
            throws IOException, InterruptedException {
        assertThat(SCRIPT).exists();
        File stdoutFile = fixtureDir.resolve("script.stdout").toFile();
        File stderrFile = fixtureDir.resolve("script.stderr").toFile();
        ProcessBuilder processBuilder = new ProcessBuilder("bash", scriptArgument);
        if (workingDirectory != null) {
            processBuilder.directory(workingDirectory);
        }
        Map<String, String> env = processBuilder.environment();
        env.put("PATH", binDir + File.pathSeparator + System.getenv("PATH"));
        env.put("REALM", REALM);
        env.put("REMOVED_HOSTS", REMOVED_HOST);
        env.put("DELETER", DELETER_HOST);
        env.put("TIMEOUT_SECONDS", "60");
        env.put("POLL_INTERVAL_SECONDS", "1");
        env.remove("LDAP_OP_TIMEOUT_SECONDS");
        env.put(STUB_FIXTURES_ENV, fixtureDir.toAbsolutePath().toString());
        env.putAll(extraEnv);
        for (String unsetVariable : unsetVariables) {
            env.remove(unsetVariable);
        }
        processBuilder.redirectInput(ProcessBuilder.Redirect.from(new File("/dev/null")));
        processBuilder.redirectOutput(stdoutFile);
        processBuilder.redirectError(stderrFile);
        Process process = processBuilder.start();
        if (!process.waitFor(120, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new AssertionError("Script did not finish within 120 seconds, stdout so far: "
                    + Files.readString(stdoutFile.toPath(), StandardCharsets.UTF_8));
        }
        return new ScriptResult(process.exitValue(),
                Files.readString(stdoutFile.toPath(), StandardCharsets.UTF_8),
                Files.readString(stderrFile.toPath(), StandardCharsets.UTF_8));
    }

    private void writeStub(String name, String content) throws IOException {
        Path stub = binDir.resolve(name);
        Files.writeString(stub, content, StandardCharsets.UTF_8);
        Files.setPosixFilePermissions(stub, PosixFilePermissions.fromString("rwxr-xr-x"));
    }

    private void writeFixture(String name, String content) throws IOException {
        Files.writeString(fixtureDir.resolve(name), content, StandardCharsets.UTF_8);
    }

    private record ScriptResult(int exitCode, String stdout, String stderr) {
    }
}
