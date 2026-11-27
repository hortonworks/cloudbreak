package com.sequenceiq.freeipa.salt;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Executes freeipa_check_replication_cleanup.sh with stubbed ldapsearch/ldapadd/ldapdelete/date/sleep/timeout commands.
 * The stubs serve the task containers, the agreements and the replica RUV entries from fixture files and record
 * what the script adds or deletes. The script runs on a surviving master and the removed host is {@link #REMOVED_HOST}.
 * <p>
 * The script measures time with {@code date +%s}. The date stub prints a fake clock (the file "clock" of the fixture directory)
 * and the sleep stub advances that clock by the time it is asked to sleep, so a script run takes no real time and the
 * poll n of a run is at (n - 1) * POLL_INTERVAL_SECONDS (10s) exactly. The ldapsearch stub can advance the clock per call as well.
 * <p>
 * The script prints its "TIMEOUT after" line to stderr only when it gives up on its own timeout, and
 * VerifyReplicationCleanupService relies on that line to tell the timeout from a run that never evaluated replication.
 */
@EnabledOnOs(OS.LINUX)
class FreeIpaCheckReplicationCleanupScriptTest {

    private static final Path SCRIPT = Path.of("src/main/resources/freeipa-salt/salt/freeipa/scripts/freeipa_check_replication_cleanup.sh");

    private static final String LIVE_HOST = "ipaserver0.example.com";

    private static final String OTHER_LIVE_HOST = "ipaserver1.example.com";

    private static final String REMOVED_HOST = "removed1.example.com";

    private static final String SECOND_REMOVED_HOST = "removed2.example.com";

    private static final String STUB_FIXTURES_ENV = "STUB_FIXTURES";

    private static final String GRACE_ENV = "RUV_RECLEAN_GRACE_SECONDS";

    private static final String SETTLE_ENV = "RUV_RECLEAN_SETTLE_SECONDS";

    private static final String MAX_ROUNDS_ENV = "RUV_RECLEAN_MAX_ROUNDS";

    private static final String STAGGER_ENV = "RUV_RECLEAN_STAGGER_SECONDS";

    private static final String LDAP_OP_TIMEOUT_ENV = "LDAP_OP_TIMEOUT_SECONDS";

    private static final String CLEANALLRUV_CONTAINER = "cn=cleanallruv,cn=tasks,cn=config";

    private static final String ABORT_CONTAINER = "cn=abort cleanallruv,cn=tasks,cn=config";

    private static final String RUNNING_TASK_FILTER = "(&(objectclass=*)(!(nsTaskExitCode=*)))";

    private static final String CLEAN_MARKER_ATTRIBUTE = "nsds5ReplicaCleanRUV";

    private static final String ABORT_MARKER_ATTRIBUTE = "nsds5ReplicaAbortCleanRUV";

    private static final String UNREADABLE_RUV = "[Replica RUVs could not be read completely]";

    private static final String RETRY_MESSAGE = "adding the task returned non-zero (it may still have been added); "
            + "will re-check on next poll";

    private static final String RECLEAN_COMMAND = "       dsconf slapd-<INSTANCE> repl-tasks cleanallruv --suffix ";

    /** Re-clean at once at the first idle poll (grace and settle time 0). */
    private static final Map<String, String> EAGER = Map.of(GRACE_ENV, "0", SETTLE_ENV, "0");

    /** A shortened grace and settle time, so a timeline of a few polls shows the same rules as the defaults (300s, 30s). */
    private static final Map<String, String> SHORT = Map.of(GRACE_ENV, "30", SETTLE_ENV, "10");

    private static final String REALM_ENV = "REALM";

    private static final String REALM = "EXAMPLE.COM";

    private static final String LDAPI_URI = "ldapi://%2Frun%2Fslapd-EXAMPLE-COM.socket";

    private static final String LDAPI_BINDING_LINE = "Binding to " + LDAPI_URI + " as root (SASL EXTERNAL)";

    private static final String PASSWORD_BINDING_LINE = "Binding to ldap://localhost as cn=Directory Manager";

    private static final String DISTINCT_FPW = "Zq9-distinct-FPW-4711";

    private static final String LDAPI_BIND = "-H ldapi://%2Frun%2Fslapd-EXAMPLE-COM.socket -Q -Y EXTERNAL";

    private static final String LDAPI_HINT = "       ldapsearch -H 'ldapi://%2Frun%2Fslapd-EXAMPLE-COM.socket' -Q -Y EXTERNAL\n";

    private static final String REMOTE_URI = "ldap://" + REMOVED_HOST + ":389";

    private static final String MARKER = "TIMEOUT after";

    private static final String FIRST_EPOCH = "1700000000";

    private static final Pattern TASK_CN = Pattern.compile("^cn: (cb-cleanallruv-(\\d+)-\\d+-\\d+)$", Pattern.MULTILINE);

    private static final Pattern WAITING = Pattern.compile("^Waiting for replication cleanup on \\S+ \\(elapsed (\\d+)s / \\d+s\\):");

    /**
     * The timeout line VerifyReplicationCleanupService matches on. VerifyReplicationCleanupServiceTest feeds the same line
     * (CLEANUP_TIMEOUT_OUTPUT) to the service to drive its timeout detection, so a change here must be mirrored there.
     */
    private static final Pattern TIMEOUT_LINE = Pattern.compile("^TIMEOUT after \\d+s waiting for FreeIPA replication cleanup on \\S+ for hosts '.*'\\.$");

    // The stubs use shell builtins only (read, printf, test) where they can: a script run starts thousands of processes.
    private static final String STUB_LDAPSEARCH = """
            #!/bin/bash
            F="$STUB_FIXTURES"
            echo "$*" >> "$F/argv.ldapsearch.log"
            scope=""
            base=""
            filter=""
            while [ $# -gt 0 ]; do
                case "$1" in
                    -w) echo "$2" >> "$F/passwords.log"; shift 2;;
                    -H|-D|-o|-Y) shift 2;;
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
            if [ -f "$F/ldapsearch.slow.from" ] && [ ! -f "$F/ldapsearch.slow.done" ]; then
                read -r slow_from < "$F/ldapsearch.slow.from"
                if [ "$now" -ge "$slow_from" ]; then
                    touch "$F/ldapsearch.slow.done"
                    read -r by < "$F/ldapsearch.slow.by"
                    echo $(( now + by )) > "$F/clock"
                fi
            fi
            if [ -f "$F/ldapsearch.advance" ]; then
                read -r by < "$F/ldapsearch.advance"
                echo $(( now + by )) > "$F/clock"
            fi
            rc=0
            case "$base" in
                "cn=cleanallruv,cn=tasks,cn=config"|"cn=abort cleanallruv,cn=tasks,cn=config")
                    # <name>.until: a task is running until the fake clock reaches that value; <name>.rc: the exit code
                    name=cleanallruv
                    if [ "$base" = "cn=abort cleanallruv,cn=tasks,cn=config" ]; then
                        name=abort
                    fi
                    if [ -f "$F/$name.until" ]; then
                        read -r until < "$F/$name.until"
                        if [ "$now" -lt "$until" ]; then
                            printf 'dn: cn=clean 8,%s\\n\\n' "$base"
                        fi
                    fi
                    if [ -f "$F/$name.rc" ]; then
                        read -r rc < "$F/$name.rc"
                    fi
                    ;;
                "cn=mapping tree,cn=config")
                    case "$filter" in
                        *nsds5replicationagreement*)
                            if [ -f "$F/agreements.ldif" ]; then
                                emit "$F/agreements.ldif"
                            fi
                            if [ -f "$F/agreements.rc" ]; then
                                read -r rc < "$F/agreements.rc"
                            fi
                            ;;
                        "(objectclass=nsds5replica)")
                            # ruv.<n>.ldif (and ruv.<n>.rc) is served for the n-th RUV search instead of the usual output;
                            # ruv-marker.ldif is served instead of ruv.ldif while the fake clock is below ruv.marker.until
                            n=0
                            if [ -f "$F/ruv.count" ]; then
                                read -r n < "$F/ruv.count"
                            fi
                            n=$(( n + 1 ))
                            echo "$n" > "$F/ruv.count"
                            marker_until=0
                            if [ -f "$F/ruv.marker.until" ]; then
                                read -r marker_until < "$F/ruv.marker.until"
                            fi
                            if [ -f "$F/ruv.hang" ]; then
                                exec /bin/sleep 20
                            elif [ -f "$F/ruv.$n.ldif" ]; then
                                emit "$F/ruv.$n.ldif"
                                if [ -f "$F/ruv.$n.rc" ]; then
                                    read -r rc < "$F/ruv.$n.rc"
                                fi
                            else
                                if [ "$now" -lt "$marker_until" ]; then
                                    emit "$F/ruv-marker.ldif"
                                elif [ -f "$F/ruv.ldif" ]; then
                                    emit "$F/ruv.ldif"
                                fi
                                if [ -f "$F/ruv.rc" ]; then
                                    read -r rc < "$F/ruv.rc"
                                fi
                            fi
                            ;;
                    esac
                    ;;
            esac
            exit "$rc"
            """;

    private static final String STUB_LDAPADD = """
            #!/bin/bash
            F="$STUB_FIXTURES"
            echo "$*" >> "$F/argv.ldapadd.log"
            count=0
            if [ -f "$F/ldapadd.count" ]; then
                read -r count < "$F/ldapadd.count"
            fi
            count=$(( count + 1 ))
            echo "$count" > "$F/ldapadd.count"
            cat > "$F/ldapadd.$count.ldif"
            read -r now < "$F/clock"
            echo "$now" > "$F/ldapadd.$count.clock"
            if [ "$count" -eq 1 ] && [ -f "$F/ldapadd.advance" ]; then
                read -r by < "$F/ldapadd.advance"
                echo $(( now + by )) > "$F/clock"
            fi
            if [ -f "$F/ldapadd.fail" ]; then
                read -r failing < "$F/ldapadd.fail"
                if [ "$count" -le "$failing" ]; then
                    echo "ldap_add: Operations error (1)" >&2
                    exit 68
                fi
            fi
            if [ -f "$F/after-add.ruv" ]; then
                cp "$F/after-add.ruv" "$F/ruv.ldif"
            fi
            echo "adding new entry"
            exit 0
            """;

    private static final String STUB_LDAPDELETE = """
            #!/bin/bash
            echo "$*" >> "$STUB_FIXTURES/argv.ldapdelete.log"
            echo "${@: -1}" >> "$STUB_FIXTURES/ldapdelete.log"
            if [ -e "$STUB_FIXTURES/delete.fail" ]; then
                echo "ldap_delete: Operations error (1)" >&2
                exit 1
            fi
            if [ ! -e "$STUB_FIXTURES/delete.noop" ]; then
                rm -f "$STUB_FIXTURES/agreements.ldif"
            fi
            exit 0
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
     * Logs "-k 5 T cmd" and runs the command. The real timeout is only used by the test with a really hanging ldapsearch,
     * which needs the exit code 124.
     */
    private static final String STUB_TIMEOUT = """
            #!/bin/bash
            echo "$1 $2 $3 $4" >> "$STUB_FIXTURES/timeout.log"
            if [ -e "$STUB_FIXTURES/ruv.hang" ]; then
                exec /usr/bin/timeout "$@"
            fi
            shift 3
            exec "$@"
            """;

    @TempDir
    Path binDir;

    @TempDir
    Path fixtureDir;

    @BeforeEach
    void setUp() throws IOException {
        writeStub("ldapsearch", STUB_LDAPSEARCH);
        writeStub("ldapadd", STUB_LDAPADD);
        writeStub("ldapdelete", STUB_LDAPDELETE);
        writeStub("date", STUB_DATE);
        writeStub("sleep", STUB_SLEEP);
        writeStub("timeout", STUB_TIMEOUT);
        writeFixture("clock", "0");
        writeRuv(replicaEntry(Suffix.IPA, element(3, LIVE_HOST), element(4, OTHER_LIVE_HOST)),
                replicaEntry(Suffix.CA, element(3, LIVE_HOST), element(4, OTHER_LIVE_HOST)));
    }

    // ---------------------------------------------------------------- the checks of the original script

    @Test
    void testEmptyTargetHostsThenSuccessWithoutQueryingLdapAndWithoutTimeoutMarker() throws Exception {
        writeRunningTask(CLEANALLRUV_CONTAINER, 100000);

        ScriptResult result = runScript(600, Map.of("TARGET_HOSTS", ""));

        assertThat(result.exitCode()).isZero();
        assertThat(result.stdout()).contains("nothing to check");
        assertThat(fixtureDir.resolve("ldapsearch.log")).doesNotExist();
        assertNoMarker(result);
    }

    @Test
    void testMissingFpwThenFailsBeforePollingWithoutTimeoutMarker() throws Exception {
        ScriptResult result = runScript(600, Map.of(), "FPW");

        assertThat(result.exitCode()).isNotZero();
        assertThat(result.stderr()).contains("FPW");
        assertThat(fixtureDir.resolve("ldapsearch.log")).doesNotExist();
        assertNoMarker(result);
    }

    @Test
    void testCleanStateThenSuccessAtOnceWithoutAddDeleteAndTimeoutMarker() throws Exception {
        ScriptResult result = runScript(600);

        assertThat(result.exitCode()).isZero();
        assertThat(result.stdout()).contains("SUCCESS").contains("after 0s");
        assertThat(result.stderr()).isEmpty();
        assertThat(ldapAdds()).isEmpty();
        assertThat(fixtureDir.resolve("ldapdelete.log")).doesNotExist();
        assertNoMarker(result);
    }

    @Test
    void testTaskContainersAreSearchedOnelevelWithTheFilterThatExcludesFinishedTasks() throws Exception {
        ScriptResult result = runScript(600);

        assertThat(result.exitCode()).isZero();
        assertThat(ldapSearchLog()).contains(
                CLEANALLRUV_CONTAINER + "|one|" + RUNNING_TASK_FILTER,
                ABORT_CONTAINER + "|one|" + RUNNING_TASK_FILTER,
                "cn=mapping tree,cn=config|sub|(objectclass=nsds5replica)");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '#', value = {
            "removed1.example.com # (&(objectclass=nsds5replicationagreement)(nsDS5ReplicaHost=removed1.example.com))",
            "removed1.example.com, removed2.example.com # (&(objectclass=nsds5replicationagreement)"
                    + "(|(nsDS5ReplicaHost=removed1.example.com)(nsDS5ReplicaHost=removed2.example.com)))",
            "' removed1.example.com ,removed2.example.com ' # (&(objectclass=nsds5replicationagreement)"
                    + "(|(nsDS5ReplicaHost=removed1.example.com)(nsDS5ReplicaHost=removed2.example.com)))"})
    void testAgreementSearchFiltersOnEveryTargetHostWithBlanksTrimmed(String targetHosts, String expectedFilter) throws Exception {
        ScriptResult result = runScript(600, Map.of("TARGET_HOSTS", targetHosts.trim()));

        assertThat(result.exitCode()).isZero();
        assertThat(ldapSearchLog()).contains("cn=mapping tree,cn=config|sub|" + expectedFilter);
    }

    @Test
    void testLingeringAgreementIsDeletedThenSuccessWithoutTimeoutMarker() throws Exception {
        String dn = agreementDn(Suffix.IPA);
        writeAgreements(dn);

        ScriptResult result = runScript(600);

        assertThat(result.exitCode()).isZero();
        assertThat(result.stdout()).contains("Removing lingering replication agreement for removed host: " + dn).contains("SUCCESS");
        assertThat(Files.readAllLines(fixtureDir.resolve("ldapdelete.log"))).containsExactly(dn);
        assertNoMarker(result);
    }

    @Test
    void testAgreementThatCannotBeDeletedThenPendingUntilTimeoutWithMarkerAndDeleteRetriedEveryPoll() throws Exception {
        String dn = agreementDn(Suffix.IPA);
        writeAgreements(dn);
        writeFixture("delete.noop", "");

        ScriptResult result = runScript(30);

        assertThat(result.exitCode()).isEqualTo(1);
        assertTimeoutMarkerLine(result);
        assertThat(result.stderr()).contains("TIMEOUT after 30s", "Lingering replication agreement(s) for host(s): " + REMOVED_HOST);
        assertThat(result.stdout()).contains("Removing lingering replication agreement").doesNotContain("SUCCESS");
        assertThat(Files.readAllLines(fixtureDir.resolve("ldapdelete.log"))).hasSize(4);
    }

    @Test
    void testFailedDeleteIsReportedAndRetriedOnTheNextPoll() throws Exception {
        String dn = agreementDn(Suffix.CA);
        writeAgreements(dn);
        writeFixture("delete.fail", "");

        ScriptResult result = runScript(20);

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(result.stdout()).contains("  delete returned non-zero for '" + dn + "' (may already be gone or recreated); "
                + "will re-check on next poll");
        assertThat(Files.readAllLines(fixtureDir.resolve("ldapdelete.log"))).containsExactly(dn, dn, dn);
    }

    @ParameterizedTest
    @ValueSource(strings = {"cleanallruv", "abort"})
    void testRunningTaskIsPendingUntilItFinishesThenSuccessWithoutLdapAdd(String name) throws Exception {
        String container = containerOf(name);
        writeRunningTask(container, 30);

        ScriptResult result = runScript(600);

        assertThat(result.exitCode()).isZero();
        assertThat(waitingElapsed(result.stdout())).containsExactly(0, 10, 20);
        assertThat(result.stdout().lines().filter(WAITING.asPredicate()))
                .hasSize(3)
                .allMatch(line -> line.endsWith("[CleanAllRUV task still active under '" + container + "']"));
        assertThat(result.stdout()).contains("SUCCESS").contains("after 30s");
        assertThat(ldapAdds()).isEmpty();
        assertNoMarker(result);
    }

    @Test
    void testTimeoutWithRunningTaskPrintsTheExactTimeoutBlockOnStderr() throws Exception {
        writeRunningTask(CLEANALLRUV_CONTAINER, 100000);

        ScriptResult result = runScript(30);

        assertThat(result.exitCode()).isEqualTo(1);
        assertTimeoutMarkerLine(result);
        assertThat(waitingElapsed(result.stdout())).containsExactly(0, 10, 20);
        assertThat(result.stdout()).doesNotContain(MARKER);
        assertThat(result.stderr()).isEqualTo(
                "TIMEOUT after 30s waiting for FreeIPA replication cleanup on ldap://localhost for hosts 'removed1.example.com'.\n"
                + "Still pending: [CleanAllRUV task still active under 'cn=cleanallruv,cn=tasks,cn=config']\n"
                + "\n"
                + "Action items (<INSTANCE> is the realm with '.' replaced by '-', see 'dsctl -l'):\n"
                + "  1. On ldap://localhost inspect 'cn=cleanallruv,cn=tasks,cn=config' for stuck tasks:\n"
                + "       ldapsearch -x -H ldap://localhost -D 'cn=Directory Manager' -w '<password>'\n"
                + "         -b 'cn=cleanallruv,cn=tasks,cn=config' -s sub '(objectclass=*)'\n"
                + "  2. If a CleanAllRUV task is wedged, abort it:\n"
                + "       dsconf slapd-<INSTANCE> repl-tasks abort-cleanallruv --suffix '<suffix>' --replica-id <rid>\n"
                + "  3. Then retry the scaling operation.\n");
    }

    @Test
    void testTimeoutOfZeroSecondsGivesUpInTheFirstPollWithoutSleeping() throws Exception {
        writeRunningTask(CLEANALLRUV_CONTAINER, 100000);

        ScriptResult result = runScript(0);

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(result.stderr()).contains("TIMEOUT after 0s");
        assertThat(result.stdout()).doesNotContain("Waiting for replication cleanup");
    }

    @ParameterizedTest
    @ValueSource(strings = {"false", "FALSE", "False"})
    void testCheckRuvFalseInAnyCaseStillSearchesTheRuvButIgnoresLeftoversAndReIssuesNothing(String checkRuv) throws Exception {
        writeRuv(leftoverEntry());

        ScriptResult result = runScript(600, mergedEnv(EAGER, Map.of("CHECK_RUV", checkRuv)));

        assertThat(result.exitCode()).isZero();
        assertThat(result.stdout()).contains("SUCCESS");
        assertThat(ldapAdds()).isEmpty();
        assertThat(ldapSearchLog()).anyMatch(line -> line.endsWith("|(objectclass=nsds5replica)"));
    }

    @Test
    void testCheckRuvFalseWithALeftoverOfTheTargetHostAloneIsSuccessWithoutLdapAdd() throws Exception {
        writeRuv(replicaEntry(Suffix.CA, element(8, REMOVED_HOST)));

        ScriptResult result = runScript(600, mergedEnv(EAGER, Map.of("CHECK_RUV", "false")));

        assertThat(result.exitCode()).isZero();
        assertThat(result.stdout()).contains("SUCCESS").contains("after 0s");
        assertThat(ldapAdds()).isEmpty();
        assertNoMarker(result);
    }

    @Test
    void testCheckRuvFalseWithACleanMarkerIsPendingUntilTheMarkerIsGoneThenSuccessWithoutLdapAdd() throws Exception {
        writeFixture("ruv-marker.ldif", replicaEntry(Suffix.CA, List.of(marker(CLEAN_MARKER_ATTRIBUTE, 5, Suffix.CA)), element(8, REMOVED_HOST)));
        writeFixture("ruv.marker.until", "30");

        ScriptResult result = runScript(600, mergedEnv(EAGER, Map.of("CHECK_RUV", "false")));

        assertThat(result.exitCode()).isZero();
        assertThat(waitingElapsed(result.stdout())).containsExactly(0, 10, 20);
        assertThat(result.stdout().lines().filter(WAITING.asPredicate())).hasSize(3)
                .allMatch(line -> line.endsWith("[CleanAllRUV of replica ID 5 on 'o=ipaca' still running here]"));
        assertThat(result.stdout()).contains("SUCCESS").contains("after 30s");
        assertThat(ldapAdds()).isEmpty();
    }

    @Test
    void testCheckRuvFalseWithAnAbortMarkerIsPendingUntilTheMarkerIsGoneThenSuccess() throws Exception {
        writeFixture("ruv-marker.ldif", replicaEntry(Suffix.CA, List.of(marker(ABORT_MARKER_ATTRIBUTE, 5, Suffix.CA)), element(3, LIVE_HOST)));
        writeFixture("ruv.marker.until", "20");

        ScriptResult result = runScript(600, Map.of("CHECK_RUV", "false"));

        assertThat(result.exitCode()).isZero();
        assertThat(waitingElapsed(result.stdout())).containsExactly(0, 10);
        assertThat(result.stdout().lines().filter(WAITING.asPredicate()))
                .allMatch(line -> line.endsWith("[Abort of CleanAllRUV of replica ID 5 on 'o=ipaca' still running here]"));
        assertThat(result.stdout()).contains("SUCCESS").contains("after 20s");
    }

    @Test
    void testCheckRuvFalseWithAMarkerThatNeverClearsTimesOutPointsAtTheAbortAndDoesNotAskForACleanOfTheLeftover() throws Exception {
        writeRuv(replicaEntry(Suffix.CA, List.of(marker(CLEAN_MARKER_ATTRIBUTE, 5, Suffix.CA)), element(8, REMOVED_HOST)));

        ScriptResult result = runScript(30, mergedEnv(EAGER, Map.of("CHECK_RUV", "false")));

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(result.stdout()).doesNotContain("SUCCESS");
        assertThat(ldapAdds()).isEmpty();
        assertTimeoutMarkerLine(result);
        assertThat(result.stderr().lines().filter(line -> line.startsWith("TIMEOUT after")).toList()).hasSize(1);
        assertThat(result.stderr().lines().filter(line -> line.startsWith("Still pending:")).toList()).singleElement()
                .asString()
                .contains("CleanAllRUV of replica ID 5 on 'o=ipaca' still running here")
                .doesNotContain("still lists removed host");
        assertThat(result.stderr())
                .contains("  2. If a CleanAllRUV task is wedged, abort it:\n"
                        + "       dsconf slapd-<INSTANCE> repl-tasks abort-cleanallruv --suffix 'o=ipaca' --replica-id 5\n"
                        + "  3. Then retry the scaling operation.\n")
                .doesNotContain("Clean the replica IDs still listed")
                .doesNotContain("--replica-id 8")
                .doesNotContain("<suffix>");
    }

    @Test
    void testCheckRuvFalseWithAFailedRuvSearchIsPendingUntilTimeoutAndNothingIsReIssued() throws Exception {
        writeRuv(leftoverEntry());
        writeFixture("ruv.rc", "1");

        ScriptResult result = runScript(30, mergedEnv(EAGER, Map.of("CHECK_RUV", "false")));

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(result.stdout()).doesNotContain("SUCCESS");
        assertThat(ldapAdds()).isEmpty();
        assertTimeoutMarkerLine(result);
        assertThat(result.stderr()).contains("TIMEOUT after 30s").contains("Still pending: " + UNREADABLE_RUV)
                .contains("ldapsearch under 'cn=mapping tree,cn=config' failed with exit code 1\n");
    }

    @ParameterizedTest
    @ValueSource(strings = {"true", "TRUE", "1", "no", "off", ""})
    void testCheckRuvOtherThanFalseKeepsRuvCheckEnabled(String checkRuv) throws Exception {
        writeRuv(leftoverEntry());

        ScriptResult result = runScript(40, Map.of("CHECK_RUV", checkRuv));

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(result.stderr()).contains("[RUV of 'o=ipaca' still lists removed host " + REMOVED_HOST + " as replica ID 8]");
    }

    // ---------------------------------------------------------------- a failed or incomplete read is pending

    @ParameterizedTest
    @ValueSource(strings = {"cleanallruv", "abort"})
    void testTaskContainerReadFailureIsPendingAndHoldsBackTheReCleanOfALeftover(String name) throws Exception {
        String container = containerOf(name);
        writeRuv(leftoverEntry());
        writeFixture(name + ".rc", "1");

        ScriptResult result = runScript(60, EAGER);

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(ldapAdds()).isEmpty();
        assertThat(result.stdout()).doesNotContain("SUCCESS");
        assertThat(result.stderr()).contains("ldapsearch under '" + container + "' failed with exit code 1\n")
                .contains("[CleanAllRUV tasks under '" + container + "' could not be read]")
                .contains("[RUV of 'o=ipaca' still lists removed host " + REMOVED_HOST + " as replica ID 8]");
    }

    @ParameterizedTest
    @ValueSource(strings = {"cleanallruv", "abort"})
    void testNoSuchObjectOnATaskContainerIsAnEmptyResultThenSuccess(String name) throws Exception {
        writeFixture(name + ".rc", "32");

        ScriptResult result = runScript(600);

        assertThat(result.exitCode()).isZero();
        assertThat(result.stdout()).contains("SUCCESS").contains("after 0s");
    }

    @Test
    void testNoSuchObjectOnATaskContainerDoesNotHoldBackTheReCleanOfALeftover() throws Exception {
        writeRuv(leftoverEntry());
        writeFixture("cleanallruv.rc", "32");
        writeFixture("abort.rc", "32");

        ScriptResult result = runScript(60, EAGER);

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(ldapAddClocks()).containsExactly(0);
    }

    @Test
    void testAgreementReadFailureIsPendingAndNothingIsDeleted() throws Exception {
        writeAgreements(agreementDn(Suffix.IPA));
        writeFixture("agreements.rc", "1");

        ScriptResult result = runScript(30);

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(fixtureDir.resolve("ldapdelete.log")).doesNotExist();
        assertThat(result.stdout()).doesNotContain("Removing lingering").doesNotContain("SUCCESS");
        assertTimeoutMarkerLine(result);
        assertThat(result.stderr()).contains("Still pending: [Replication agreements could not be read]");
    }

    @Test
    void testNoSuchObjectOnTheAgreementSearchIsAnEmptyResultThenSuccess() throws Exception {
        writeFixture("agreements.rc", "32");

        ScriptResult result = runScript(600);

        assertThat(result.exitCode()).isZero();
        assertThat(result.stdout()).contains("SUCCESS");
    }

    @Test
    void testRuvSearchFailureWithPartialOutputIsPendingAsAWholeAndNothingIsReCleaned() throws Exception {
        writeRuv(leftoverEntry());
        writeFixture("ruv.rc", "1");

        ScriptResult result = runScript(60, EAGER);

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(ldapAdds()).isEmpty();
        assertThat(result.stdout()).doesNotContain("SUCCESS").doesNotContain("still lists removed host");
        assertThat(result.stderr()).contains("Still pending: " + UNREADABLE_RUV);
    }

    @Test
    void testRuvSearchFailingInOnePollOnlyIsPendingInThatPollThenSuccess() throws Exception {
        writeRunningTask(CLEANALLRUV_CONTAINER, 10);
        writeRuvPoll(2, "", 1);

        ScriptResult result = runScript(600);

        assertThat(result.exitCode()).isZero();
        assertThat(waitingElapsed(result.stdout())).containsExactly(0, 10);
        assertThat(lineContaining(result.stdout(), "(elapsed 10s")).endsWith(UNREADABLE_RUV);
        assertThat(result.stdout()).contains("SUCCESS").contains("after 20s");
    }

    static Stream<Arguments> unreadableRuvs() {
        String leftover = replicaEntry(Suffix.CA, element(8, REMOVED_HOST));
        String cleanMarker = replicaEntry(Suffix.CA, List.of(marker(CLEAN_MARKER_ATTRIBUTE, 5, Suffix.CA)), element(3, LIVE_HOST));
        String abortMarker = replicaEntry(Suffix.CA, List.of(marker(ABORT_MARKER_ATTRIBUTE, 5, Suffix.CA)), element(3, LIVE_HOST));
        return Stream.of(
                Arguments.of("no replica entry at all", ""),
                Arguments.of("only entries that are not replica entries", "dn: cn=changelog5,cn=config\ncn: changelog5\n\n"),
                Arguments.of("replica entry without nsds50ruv", replicaEntry(Suffix.CA)),
                Arguments.of("leftover without nsDS5ReplicaRoot", leftover.replace("nsDS5ReplicaRoot: o=ipaca\n", "")),
                Arguments.of("leftover with base64 nsDS5ReplicaRoot", unreadableSuffix(leftover)),
                Arguments.of("clean marker with base64 nsDS5ReplicaRoot", unreadableSuffix(cleanMarker)),
                Arguments.of("abort marker without nsDS5ReplicaRoot", abortMarker.replace("nsDS5ReplicaRoot: o=ipaca\n", "")),
                Arguments.of("a good entry and one without nsds50ruv", replicaEntry(Suffix.IPA, element(3, LIVE_HOST))
                        + replicaEntry(Suffix.CA)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("unreadableRuvs")
    void testUnreadableRuvIsPendingNeverSuccessAndNothingIsReCleaned(String description, String ruv) throws Exception {
        writeRuv(ruv);

        ScriptResult result = runScript(60, EAGER);

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(ldapAdds()).isEmpty();
        assertThat(result.stdout()).doesNotContain("SUCCESS");
        assertThat(lineContaining(result.stdout(), "(elapsed 0s")).contains(UNREADABLE_RUV);
        assertTimeoutMarkerLine(result);
        assertThat(result.stderr()).contains(UNREADABLE_RUV);
    }

    @Test
    void testEntryWithUnreadableSuffixThatListsNoLeftoverAndNoMarkerIsNotPending() throws Exception {
        writeRuv(unreadableSuffix(replicaEntry(Suffix.CA, element(3, LIVE_HOST))));

        ScriptResult result = runScript(600);

        assertThat(result.exitCode()).isZero();
        assertThat(result.stdout()).contains("SUCCESS");
    }

    // ---------------------------------------------------------------- leftovers in the RUV

    @ParameterizedTest
    @ValueSource(strings = {"ldap://removed1.example.com:389", "ldaps://removed1.example.com:636", "ldap://removed1.example.com",
            "ldap://REMOVED1.EXAMPLE.COM:389", "ldaps://Removed1.Example.Com:636"})
    void testLeftoverIsRecognizedWithEitherSchemeNoPortAndAnyCaseOfTheHost(String url) throws Exception {
        writeRuv(replicaEntry(Suffix.CA, "{replica 8 " + url + "} 6501a0b3000000040000 6501b0b3000000040000"));

        ScriptResult result = runScript(30);

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(result.stdout()).doesNotContain("SUCCESS");
        assertThat(lineContaining(result.stdout(), "(elapsed 20s"))
                .endsWith("[RUV of 'o=ipaca' still lists removed host " + REMOVED_HOST + " as replica ID 8]");
    }

    @Test
    void testTargetHostsAreMatchedCaseInsensitivelyAndTrimmed() throws Exception {
        writeRuv(leftoverEntry());

        ScriptResult result = runScript(30, Map.of("TARGET_HOSTS", " Removed1.Example.COM , other.example.com"));

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(result.stderr()).contains("[RUV of 'o=ipaca' still lists removed host " + REMOVED_HOST + " as replica ID 8]");
    }

    @Test
    void testElementsOfOtherHostsAreIgnoredEvenWhenTheNameOnlyStartsLikeARemovedHost() throws Exception {
        writeRuv(replicaEntry(Suffix.IPA, element(3, LIVE_HOST), element(9, "removed1.example.com.evil.org"),
                element(10, "removed10.example.com"), element(11, "xremoved1.example.com")));

        ScriptResult result = runScript(600);

        assertThat(result.exitCode()).isZero();
        assertThat(result.stdout()).contains("SUCCESS").contains("after 0s");
        assertThat(ldapAdds()).isEmpty();
    }

    @Test
    void testLeftoverPendingEveryPollThenSuccessOnceItIsGone() throws Exception {
        writeRuv(leftoverEntry());
        writeRuvPoll(4, replicaEntry(Suffix.CA, element(3, LIVE_HOST)), 0);

        ScriptResult result = runScript(600);

        assertThat(result.exitCode()).isZero();
        assertThat(waitingElapsed(result.stdout())).containsExactly(0, 10, 20);
        assertThat(result.stdout()).contains("SUCCESS").contains("after 30s");
        assertThat(ldapAdds()).isEmpty();
        assertNoMarker(result);
    }

    @Test
    void testLeftoversOfTwoRemovedHostsInTwoSuffixesAreAllReportedAndListedInTheTimeoutBlock() throws Exception {
        writeRuv(replicaEntry(Suffix.IPA, element(3, LIVE_HOST), element(8, REMOVED_HOST), element(9, SECOND_REMOVED_HOST)),
                replicaEntry(Suffix.CA, element(3, LIVE_HOST), element(10, SECOND_REMOVED_HOST), element(11, REMOVED_HOST)));

        ScriptResult result = runScript(30, Map.of("TARGET_HOSTS", REMOVED_HOST + "," + SECOND_REMOVED_HOST));

        assertThat(result.exitCode()).isEqualTo(1);
        String pending = "Still pending:"
                + " [RUV of 'dc=example,dc=com' still lists removed host " + REMOVED_HOST + " as replica ID 8]"
                + " [RUV of 'dc=example,dc=com' still lists removed host " + SECOND_REMOVED_HOST + " as replica ID 9]"
                + " [RUV of 'o=ipaca' still lists removed host " + SECOND_REMOVED_HOST + " as replica ID 10]"
                + " [RUV of 'o=ipaca' still lists removed host " + REMOVED_HOST + " as replica ID 11]";
        assertThat(result.stderr()).contains(pending)
                .contains(RECLEAN_COMMAND + "'dc=example,dc=com' --replica-id 8 --force-cleaning\n"
                        + RECLEAN_COMMAND + "'dc=example,dc=com' --replica-id 9 --force-cleaning\n"
                        + RECLEAN_COMMAND + "'o=ipaca' --replica-id 10 --force-cleaning\n"
                        + RECLEAN_COMMAND + "'o=ipaca' --replica-id 11 --force-cleaning\n"
                        + "  4. Then retry the scaling operation.\n");
    }

    @Test
    void testLeftoverInAnEntryWhoseDnIsBase64EncodedIsFoundInThatEntryAndSuffix() throws Exception {
        writeRuv(replicaEntry(Suffix.IPA, element(3, LIVE_HOST)),
                replicaEntry(Suffix.CA, element(8, REMOVED_HOST)).replace("dn: ", "dn:: "));

        ScriptResult result = runScript(30);

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(result.stderr()).contains("Still pending: [RUV of 'o=ipaca' still lists removed host " + REMOVED_HOST
                + " as replica ID 8]\n");
    }

    // ---------------------------------------------------------------- clean markers

    @ParameterizedTest
    @CsvSource({"nsds5ReplicaCleanRUV, [CleanAllRUV of replica ID 5 on 'o=ipaca' still running here]",
            "NSDS5REPLICACLEANRUV, [CleanAllRUV of replica ID 5 on 'o=ipaca' still running here]",
            "nsds5ReplicaAbortCleanRUV, [Abort of CleanAllRUV of replica ID 5 on 'o=ipaca' still running here]"})
    void testMarkerOfAnUnrelatedReplicaIdIsPendingUntilItIsGoneThenSuccess(String attribute, String expectedPending) throws Exception {
        writeFixture("ruv-marker.ldif", replicaEntry(Suffix.CA, List.of(marker(attribute, 5, Suffix.CA)), element(3, LIVE_HOST)));
        writeFixture("ruv.marker.until", "30");

        ScriptResult result = runScript(600);

        assertThat(result.exitCode()).isZero();
        assertThat(waitingElapsed(result.stdout())).containsExactly(0, 10, 20);
        assertThat(result.stdout().lines().filter(WAITING.asPredicate())).hasSize(3).allMatch(line -> line.endsWith(expectedPending));
        assertThat(result.stdout()).contains("SUCCESS").contains("after 30s");
        assertThat(ldapAdds()).isEmpty();
    }

    @Test
    void testCleanMarkerInTheTimeoutBlockListsItsConcreteAbortCommandPerMarker() throws Exception {
        writeFixture("ruv.ldif", replicaEntry(Suffix.IPA, List.of(marker(CLEAN_MARKER_ATTRIBUTE, 5, Suffix.IPA)), element(3, LIVE_HOST))
                + replicaEntry(Suffix.CA, List.of(marker(CLEAN_MARKER_ATTRIBUTE, 6, Suffix.CA)), element(3, LIVE_HOST)));

        ScriptResult result = runScript(30);

        assertThat(result.exitCode()).isEqualTo(1);
        assertTimeoutMarkerLine(result);
        assertThat(result.stderr())
                .contains("Still pending: [CleanAllRUV of replica ID 5 on 'dc=example,dc=com' still running here]"
                        + " [CleanAllRUV of replica ID 6 on 'o=ipaca' still running here]\n")
                .contains("  2. If a CleanAllRUV task is wedged, abort it:\n"
                        + "       dsconf slapd-<INSTANCE> repl-tasks abort-cleanallruv --suffix 'dc=example,dc=com' --replica-id 5\n"
                        + "       dsconf slapd-<INSTANCE> repl-tasks abort-cleanallruv --suffix 'o=ipaca' --replica-id 6\n"
                        + "  3. Then retry the scaling operation.\n")
                .doesNotContain("--suffix '<suffix>'");
    }

    @Test
    void testAbortMarkerInTheTimeoutBlockHasNoConcreteAbortCommand() throws Exception {
        writeFixture("ruv.ldif", replicaEntry(Suffix.CA, List.of(marker(ABORT_MARKER_ATTRIBUTE, 5, Suffix.CA)), element(3, LIVE_HOST)));

        ScriptResult result = runScript(30);

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(result.stderr())
                .contains("Still pending: [Abort of CleanAllRUV of replica ID 5 on 'o=ipaca' still running here]\n")
                .contains("  2. If a CleanAllRUV task is wedged, abort it:\n"
                        + "       dsconf slapd-<INSTANCE> repl-tasks abort-cleanallruv --suffix '<suffix>' --replica-id <rid>\n"
                        + "  3. Then retry the scaling operation.\n")
                .doesNotContain("--replica-id 5");
    }

    @Test
    void testMarkerWithAReplicaIdThatOnlyStartsLikeTheLeftoverIsAnotherCleanAndHoldsBackTheReClean() throws Exception {
        writeRuv(replicaEntry(Suffix.CA, List.of(marker(CLEAN_MARKER_ATTRIBUTE, 80, Suffix.CA)), element(8, REMOVED_HOST)));

        ScriptResult result = runScript(60, EAGER);

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(ldapAdds()).isEmpty();
        assertThat(result.stderr()).contains("Still pending: [CleanAllRUV of replica ID 80 on 'o=ipaca' still running here]"
                + " [RUV of 'o=ipaca' still lists removed host " + REMOVED_HOST + " as replica ID 8]\n");
    }

    // ---------------------------------------------------------------- the re-clean timeline

    @Test
    void testReCleanRoundsWithTheDefaultTimesFollowSettleTimeAfterTheNextIdlePollAndStopAfterThreeRounds() throws Exception {
        writeRuv(leftoverEntry());

        ScriptResult result = runScript(440);

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(waitingElapsed(result.stdout())).isEqualTo(pollTimes(0, 430));
        assertThat(ldapAddClocks()).containsExactly(300, 340, 380);
        assertThat(addsPerPoll(result.stdout())).isEqualTo(Map.of(300, 1, 340, 1, 380, 1));
        List<String> adds = ldapAdds();
        adds.forEach(add -> assertTaskLdif(add, "o=ipaca", "8"));
        assertThat(adds.stream().map(FreeIpaCheckReplicationCleanupScriptTest::taskCn).toList()).containsExactly(
                "cb-cleanallruv-8-1700000300-1", "cb-cleanallruv-8-1700000340-2", "cb-cleanallruv-8-1700000380-3");
        assertThat(result.stdout().lines().filter(line -> line.startsWith("Re-issuing")).findFirst().orElseThrow())
                .isEqualTo("Re-issuing CleanAllRUV for replica ID 8 on 'o=ipaca' as task 'cb-cleanallruv-8-1700000300-1'");
        assertTimeoutMarkerLine(result);
        assertThat(result.stderr()).contains("TIMEOUT after 440s")
                .contains("  3. Clean the replica IDs still listed in an RUV with a new task (this check re-issued CleanAllRUV\n"
                        + "     3 time(s); a clean still running must be aborted first).\n"
                        + "     'ipa-replica-manage clean-dangling-ruv' cleans nothing while the finished task entry exists "
                        + "(about an hour):\n"
                        + RECLEAN_COMMAND + "'o=ipaca' --replica-id 8 --force-cleaning\n"
                        + "  4. Then retry the scaling operation.\n");
    }

    @Test
    void testNoRoundBeforeTheGraceEvenThoughTheSettleTimePassed() throws Exception {
        writeRuv(leftoverEntry());

        ScriptResult result = runScript(90, SHORT);

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(addsPerPoll(result.stdout())).doesNotContainKey(20).containsKey(30);
        assertThat(ldapAddClocks()).startsWith(30);
    }

    @ParameterizedTest
    @CsvSource({"30, 10, 0, 30", "30, 10, 10, 40", "30, 10, 20, 50", "0, 30, 0, 30", "0, 20, 0, 20", "50, 10, 0, 50", "50, 10, 20, 70",
            "20, 50, 0, 50", "0, 0, 0, 0"})
    void testFirstRoundIsAtTheLaterOfGracePlusStaggerAndSettleTimeFromTheFirstIdlePoll(int grace, int settle, int stagger,
            int expectedFirstRound) throws Exception {
        writeRuv(leftoverEntry());

        ScriptResult result = runScript(expectedFirstRound + 60, Map.of(GRACE_ENV, String.valueOf(grace),
                SETTLE_ENV, String.valueOf(settle), STAGGER_ENV, String.valueOf(stagger)));

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(ldapAddClocks()).first().isEqualTo(expectedFirstRound);
    }

    @ParameterizedTest
    @CsvSource({"task, 20, 50", "task, 40, 70", "marker, 20, 50", "marker, 40, 70"})
    void testCleanRunningHereHoldsBackTheReCleanAndTheSettleTimeCountsFromTheFirstIdlePoll(String hold, int heldUntil,
            int firstRound) throws Exception {
        writeRuv(leftoverEntry());
        if ("task".equals(hold)) {
            writeRunningTask(CLEANALLRUV_CONTAINER, heldUntil);
        } else {
            writeFixture("ruv-marker.ldif", replicaEntry(Suffix.CA, List.of(marker(CLEAN_MARKER_ATTRIBUTE, 8, Suffix.CA)),
                    element(3, LIVE_HOST), element(8, REMOVED_HOST)));
            writeFixture("ruv.marker.until", String.valueOf(heldUntil));
        }

        // grace 40 and settle time 30: the round is at heldUntil + 30 (the grace alone would allow 40)
        ScriptResult result = runScript(firstRound + 60, Map.of(GRACE_ENV, "40", SETTLE_ENV, "30"));

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(ldapAddClocks()).first().isEqualTo(firstRound);
        assertThat(addsPerPoll(result.stdout())).containsEntry(firstRound, 1);
        String holdText = "task".equals(hold) ? "[CleanAllRUV task still active under '" + CLEANALLRUV_CONTAINER + "']"
                : "[CleanAllRUV of replica ID 8 on 'o=ipaca' still running here]";
        assertThat(lineContaining(result.stdout(), "(elapsed " + (heldUntil - 10) + "s")).contains(holdText);
        assertThat(lineContaining(result.stdout(), "(elapsed " + heldUntil + "s")).doesNotContain(holdText);
    }

    @ParameterizedTest
    @CsvSource({"10, 120, 20, 40, 60", "20, 140, 20, 50, 80"})
    void testNextRoundComesSettleTimeAfterTheNextIdlePoll(int settle, int timeout, int first, int second, int third)
            throws Exception {
        writeRuv(leftoverEntry());

        ScriptResult result = runScript(timeout, Map.of(GRACE_ENV, "20", SETTLE_ENV, String.valueOf(settle)));

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(ldapAddClocks()).containsExactly(first, second, third);
    }

    @Test
    void testPollWithoutLeftoverResetsTheIdleTimeEvenWhenSomethingElseKeepsTheCheckPending() throws Exception {
        // the agreement stays, so the poll at 10s without a leftover does not end the run, but it ends the idle time of 0s:
        // the leftover is back at 20s, so the round comes at 40s (settle time 20s) and not at 20s
        writeRuv(leftoverEntry());
        writeAgreements(agreementDn(Suffix.IPA));
        writeFixture("delete.noop", "");
        writeRuvPoll(2, replicaEntry(Suffix.CA, element(3, LIVE_HOST)), 0);

        ScriptResult result = runScript(100, Map.of(GRACE_ENV, "0", SETTLE_ENV, "20"));

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(ldapAddClocks()).startsWith(40);
    }

    @ParameterizedTest
    @CsvSource({"0", "1", "2", "5"})
    void testRoundsAreCappedByMaxRounds(int maxRounds) throws Exception {
        writeRuv(leftoverEntry());

        // a round at every poll, and polls that may still re-clean after the last round the cap allows
        ScriptResult result = runScript(70 + 10 * maxRounds, Map.of(GRACE_ENV, "0", SETTLE_ENV, "0",
                MAX_ROUNDS_ENV, String.valueOf(maxRounds)));

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(ldapAddClocks()).isEqualTo(IntStream.range(0, maxRounds).map(i -> i * 10).boxed().toList());
        if (maxRounds > 0) {
            assertThat(result.stderr()).contains("     " + maxRounds + " time(s); a clean still running must be aborted first)");
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 1000})
    void testRoundsWhoseAddFailedCountTooAndThePrintedHintSaysTheTaskMayStillHaveBeenAdded(int failingAdds) throws Exception {
        writeRuv(leftoverEntry());
        writeFixture("ldapadd.fail", String.valueOf(failingAdds));

        ScriptResult result = runScript(100, EAGER);

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(ldapAddClocks()).containsExactly(0, 10, 20);
        assertThat(result.stdout().lines().filter(line -> line.equals("  " + RETRY_MESSAGE)).count()).isEqualTo(Math.min(failingAdds, 3));
        assertThat(result.stderr()).contains("     3 time(s); a clean still running must be aborted first)");
    }

    @Test
    void testReCleanThatSucceedsEndsTheRunWithSuccessInTheNextPoll() throws Exception {
        writeRuv(leftoverEntry());
        writeFixture("after-add.ruv", replicaEntry(Suffix.CA, element(3, LIVE_HOST)));

        ScriptResult result = runScript(600, SHORT);

        assertThat(result.exitCode()).isZero();
        assertThat(ldapAddClocks()).containsExactly(30);
        assertThat(result.stdout()).contains("SUCCESS").contains("after 40s");
        assertNoMarker(result);
    }

    @ParameterizedTest
    @CsvSource({"59, 0, 60", "60, 1, 60", "69, 1, 70", "70, 2, 70"})
    void testNoRoundIsIssuedAfterTheLastMinuteBeforeTheTimeoutAndNoExtraPollFollows(int timeoutSeconds, int expectedRounds,
            int expectedElapsed) throws Exception {
        writeRuv(leftoverEntry());

        ScriptResult result = runScript(timeoutSeconds, Map.of(GRACE_ENV, "0", SETTLE_ENV, "0", MAX_ROUNDS_ENV, "100"));

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(ldapAdds()).hasSize(expectedRounds);
        assertThat(result.stderr()).contains("TIMEOUT after " + expectedElapsed + "s");
    }

    @Test
    void testTwoLeftoversGetTwoAddsPerRoundWithUniqueTaskNamesAndOneRoundCounts() throws Exception {
        writeRuv(replicaEntry(Suffix.IPA, element(3, LIVE_HOST), element(9, REMOVED_HOST)),
                replicaEntry(Suffix.CA, element(3, LIVE_HOST), element(8, REMOVED_HOST)));

        ScriptResult result = runScript(80, Map.of(GRACE_ENV, "0", SETTLE_ENV, "0", MAX_ROUNDS_ENV, "2"));

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(ldapAddClocks()).containsExactly(0, 0, 10, 10);
        assertThat(addsPerPoll(result.stdout())).isEqualTo(Map.of(0, 2, 10, 2));
        List<String> adds = ldapAdds();
        for (int i = 0; i < adds.size(); i++) {
            assertTaskLdif(adds.get(i), i % 2 == 0 ? "dc=example,dc=com" : "o=ipaca", i % 2 == 0 ? "9" : "8");
        }
        assertThat(adds.stream().map(FreeIpaCheckReplicationCleanupScriptTest::taskCn).toList()).containsExactly(
                "cb-cleanallruv-9-1700000000-1", "cb-cleanallruv-8-1700000000-2",
                "cb-cleanallruv-9-1700000010-3", "cb-cleanallruv-8-1700000010-4");
        assertThat(result.stderr()).contains("     2 time(s); a clean still running must be aborted first)")
                .contains("--suffix 'dc=example,dc=com' --replica-id 9 --force-cleaning\n"
                        + "       dsconf slapd-<INSTANCE> repl-tasks cleanallruv --suffix 'o=ipaca' --replica-id 8 --force-cleaning\n");
    }

    @Test
    void testTwoLeftoversOfOneSuffixAndOneHoldingCleanGetNoAddUntilTheHoldIsGone() throws Exception {
        writeRuv(replicaEntry(Suffix.CA, element(8, REMOVED_HOST), element(9, SECOND_REMOVED_HOST)));
        writeRunningTask(ABORT_CONTAINER, 30);

        ScriptResult result = runScript(100, Map.of("TARGET_HOSTS", REMOVED_HOST + "," + SECOND_REMOVED_HOST,
                GRACE_ENV, "0", SETTLE_ENV, "10"));

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(ldapAddClocks()).startsWith(40, 40);
    }

    // ---------------------------------------------------------------- the default stagger of a host

    @ParameterizedTest
    @CsvSource({"ipaserver0.example.com, 10", "ipaserver1.example.com, 10", "ipaserver2.example.com, 10",
            "ipaserver1.example.com, 20"})
    void testDefaultStaggerFromTheHostNameDelaysTheFirstRound(String host, int pollInterval) throws Exception {
        writeRuv(leftoverEntry());
        int grace = 2 * pollInterval;
        int expectedFirstRound = grace + expectedStagger(host, pollInterval);

        ScriptResult result = runScript(expectedFirstRound + 60, Map.of("HOSTNAME", host,
                "POLL_INTERVAL_SECONDS", String.valueOf(pollInterval), GRACE_ENV, String.valueOf(grace),
                SETTLE_ENV, String.valueOf(pollInterval)), STAGGER_ENV);

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(ldapAddClocks()).first().isEqualTo(expectedFirstRound);
    }

    @Test
    void testDefaultStaggerIsZeroOneOrTwoPollIntervalsAndTheTestHostsCoverAllThree() throws Exception {
        List<Integer> staggers = Stream.of("ipaserver0.example.com", "ipaserver1.example.com", "ipaserver2.example.com")
                .map(host -> {
                    try {
                        return expectedStagger(host, 10);
                    } catch (IOException | InterruptedException e) {
                        throw new IllegalStateException(e);
                    }
                })
                .sorted().toList();

        assertThat(staggers).containsExactly(0, 10, 20);
    }

    // ---------------------------------------------------------------- the time limit of every LDAP call

    @Test
    void testEveryLdapCallRunsUnderTimeoutWithKillAfterFiveAndTheOperationTimeout() throws Exception {
        writeRuv(leftoverEntry());
        writeAgreements(agreementDn(Suffix.IPA));
        writeFixture("after-add.ruv", replicaEntry(Suffix.CA, element(3, LIVE_HOST)));

        ScriptResult result = runScript(600, Map.of(LDAP_OP_TIMEOUT_ENV, "17", GRACE_ENV, "0", SETTLE_ENV, "0"));

        assertThat(result.exitCode()).isZero();
        assertThat(ldapAdds()).hasSize(1);
        assertThat(timeoutLog()).contains("-k 5 17 ldapsearch", "-k 5 17 ldapdelete", "-k 5 17 ldapadd")
                .allMatch(line -> line.matches("-k 5 17 (ldapsearch|ldapdelete|ldapadd)"));
    }

    @Test
    void testDefaultOperationTimeoutIsThirtySeconds() throws Exception {
        ScriptResult result = runScript(600);

        assertThat(result.exitCode()).isZero();
        assertThat(timeoutLog()).isNotEmpty().allMatch(line -> line.equals("-k 5 30 ldapsearch"));
    }

    @ParameterizedTest
    @CsvSource({"40, '30,20', 90", "25, '30,30,10', 85"})
    void testOperationTimeoutIsCutShortByTheHardDeadlineMinusTheKillGraceAndNoSearchRunsOnceNoSecondIsLeft(int secondsPerSearch,
            String expectedTimeouts, int expectedElapsed) throws Exception {
        // the hard deadline is TIMEOUT_SECONDS + 60 = 65s and a search needs 5s of kill grace on top of its limit, so the limit
        // is 60s - elapsed. Every search takes secondsPerSearch of fake time. The first poll (5 searches) starts before the
        // timeout; once less than 1s is left its searches are skipped, and so are all searches of the second poll that ends the run
        writeRunningTask(CLEANALLRUV_CONTAINER, 100000);
        writeFixture("ldapsearch.advance", String.valueOf(secondsPerSearch));

        ScriptResult result = runScript(5, Map.of());

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(timeoutLog()).containsExactlyElementsOf(
                Stream.of(expectedTimeouts.split(",")).map(seconds -> "-k 5 " + seconds + " ldapsearch").toList());
        assertThat(argvLog("ldapsearch")).hasSize(expectedTimeouts.split(",").length);
        assertThat(result.stderr()).contains("TIMEOUT after " + expectedElapsed + "s")
                .contains("ldapsearch under 'cn=cleanallruv,cn=tasks,cn=config' skipped: the hard deadline is reached\n");
    }

    @ParameterizedTest
    @CsvSource({"40, 20", "50, 10", "55, 5"})
    void testTimeLimitNearTheHardDeadlineIsReducedByTheFiveSecondsKillGrace(int elapsedAfterFirstSearch, int expectedLimit)
            throws Exception {
        // TIMEOUT_SECONDS 5: the hard deadline is 65s. The first search of the run takes elapsedAfterFirstSearch seconds,
        // so the other four searches of the first poll start then and get 65 - 5 - elapsed seconds (e.g. 5s at 55s, not 10s)
        writeRunningTask(CLEANALLRUV_CONTAINER, 100000);
        writeFixture("ldapsearch.slow.from", "0");
        writeFixture("ldapsearch.slow.by", String.valueOf(elapsedAfterFirstSearch));

        ScriptResult result = runScript(5);

        assertThat(result.exitCode()).isEqualTo(1);
        List<String> expected = new ArrayList<>(List.of("-k 5 30 ldapsearch"));
        IntStream.range(0, 4).forEach(i -> expected.add("-k 5 " + expectedLimit + " ldapsearch"));
        assertThat(timeoutLog().subList(0, 5)).containsExactlyElementsOf(expected);
    }

    @Test
    void testPollThatStartsAtTheTimeoutPlusFiftyFiveSecondsRunsNoSearchAndTheRunTimesOut() throws Exception {
        // TIMEOUT_SECONDS 5: the first search takes 50s, so the first poll ends at 50s and the second one starts at 60s,
        // when 65s - 5s of kill grace - 60s = 0s are left
        writeRunningTask(CLEANALLRUV_CONTAINER, 100000);
        writeFixture("ldapsearch.slow.from", "0");
        writeFixture("ldapsearch.slow.by", "50");

        ScriptResult result = runScript(5);

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(waitingElapsed(result.stdout())).containsExactly(50);
        assertThat(argvLog("ldapsearch")).hasSize(5);
        assertThat(timeoutLog()).hasSize(5);
        assertTimeoutMarkerLine(result);
        assertThat(result.stderr()).contains("TIMEOUT after 60s");
        assertThat(result.stderr().lines().filter(line -> line.endsWith("skipped: the hard deadline is reached")).toList())
                .containsExactly(
                        "ldapsearch under 'cn=cleanallruv,cn=tasks,cn=config' skipped: the hard deadline is reached",
                        "ldapsearch under 'cn=abort cleanallruv,cn=tasks,cn=config' skipped: the hard deadline is reached",
                        "ldapsearch under 'cn=mapping tree,cn=config' skipped: the hard deadline is reached",
                        "ldapsearch under 'cn=mapping tree,cn=config' skipped: the hard deadline is reached",
                        "ldapsearch under 'cn=mapping tree,cn=config' skipped: the hard deadline is reached");
        assertThat(result.stderr()).contains("Still pending: [CleanAllRUV tasks under 'cn=cleanallruv,cn=tasks,cn=config' could not be read]");
        assertThat(result.stdout()).doesNotContain("SUCCESS");
    }

    @Test
    void testPollThatStartsOneSecondBeforeTheTimeoutPlusFiftyFiveSecondsStillSearchesWithAOneSecondLimit() throws Exception {
        writeRunningTask(CLEANALLRUV_CONTAINER, 100000);
        writeFixture("ldapsearch.slow.from", "0");
        writeFixture("ldapsearch.slow.by", "49");

        ScriptResult result = runScript(5);

        assertThat(result.exitCode()).isEqualTo(1);
        List<String> expected = new ArrayList<>(List.of("-k 5 30 ldapsearch"));
        IntStream.range(0, 4).forEach(i -> expected.add("-k 5 11 ldapsearch"));
        IntStream.range(0, 5).forEach(i -> expected.add("-k 5 1 ldapsearch"));
        assertThat(timeoutLog()).containsExactlyElementsOf(expected);
        assertThat(result.stderr()).contains("TIMEOUT after 59s").doesNotContain("skipped");
    }

    @Test
    void testAgreementIsNotDeletedOnceNoSecondIsLeftForTheDeleteAndTheRunTimesOut() throws Exception {
        String dn = agreementDn(Suffix.IPA);
        writeAgreements(dn);
        writeFixture("delete.noop", "");
        // the third search of the run (the one that lists the agreements) starts at 50s and ends at 75s, after 60s
        writeFixture("ldapsearch.advance", "25");

        ScriptResult result = runScript(5);

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(result.stdout().lines().filter(line -> line.startsWith("Not removing")))
                .containsExactly("Not removing '" + dn + "': the hard deadline is reached");
        assertThat(result.stdout()).doesNotContain("Removing lingering");
        assertThat(fixtureDir.resolve("argv.ldapdelete.log")).doesNotExist();
        assertTimeoutMarkerLine(result);
    }

    @Test
    void testHungLdapSearchIsCutOffAfterTheOperationTimeoutAndTheRuvIsPending() throws Exception {
        writeFixture("ruv.hang", "");
        long start = System.nanoTime();

        ScriptResult result = runScript(20, Map.of(LDAP_OP_TIMEOUT_ENV, "1"));

        assertThat(TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - start)).isLessThan(20);
        assertThat(result.exitCode()).isEqualTo(1);
        assertTimeoutMarkerLine(result);
        assertThat(result.stdout()).doesNotContain("SUCCESS");
        assertThat(result.stderr()).contains("Still pending: " + UNREADABLE_RUV);
        assertThat(result.stderr()).contains("failed with exit code 124");
        assertThat(timeoutLog()).contains("-k 5 1 ldapsearch");
    }

    @Test
    void testFailedReadLogsTheExitCodeOnStderrAndNeverThePassword() throws Exception {
        writeFixture("agreements.rc", "49");

        ScriptResult result = runScript(20, Map.of("FPW", DISTINCT_FPW));

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(result.stderr()).contains("ldapsearch under 'cn=mapping tree,cn=config' failed with exit code 49\n")
                .doesNotContain(DISTINCT_FPW);
        assertThat(result.stdout()).doesNotContain(DISTINCT_FPW);
        assertThat(result.stdout().lines().filter(line -> line.contains("failed with exit code"))).isEmpty();
    }

    @Test
    void testFailedReadLogsTheFirstTwoLinesOfTheSearchOutputIndentedOnStderrAndNotTheThirdNorThePassword() throws Exception {
        String first = "ldap_sasl_bind(SIMPLE): Can't contact LDAP server (-1)";
        String second = "additional info: error:0A000086:SSL routines::certificate verify failed";
        String third = "third line that must not be shown";
        writeFixture("agreements.ldif", first + "\n" + second + "\n" + third + "\n");
        writeFixture("agreements.rc", "255");

        ScriptResult result = runScript(20, Map.of("FPW", DISTINCT_FPW));

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(result.stderr()).contains("ldapsearch under 'cn=mapping tree,cn=config' failed with exit code 255\n"
                + "  " + first + "\n"
                + "  " + second + "\n")
                .doesNotContain(third)
                .doesNotContain(DISTINCT_FPW);
        assertThat(result.stderr().lines().filter(line -> line.contains(first)).toList()).isNotEmpty().allMatch(line -> line.equals("  " + first));
        assertThat(result.stdout()).doesNotContain(DISTINCT_FPW).doesNotContain(third);
    }

    @Test
    void testNoSuchObjectIsNotLoggedAsAFailedRead() throws Exception {
        writeFixture("agreements.rc", "32");
        writeFixture("cleanallruv.rc", "32");

        ScriptResult result = runScript(600);

        assertThat(result.exitCode()).isZero();
        assertThat(result.stderr()).isEmpty();
    }

    // ---------------------------------------------------------------- the end of a round and of the run

    @Test
    void testRoundIsStoppedBeforeTheNextAddWhenTheFirstAddTookUsPastTheLastMinuteAndStillCountsAsOneRound() throws Exception {
        writeRuv(replicaEntry(Suffix.IPA, element(3, LIVE_HOST), element(9, REMOVED_HOST)),
                replicaEntry(Suffix.CA, element(3, LIVE_HOST), element(8, REMOVED_HOST)));
        // the first add ends at 50s, after TIMEOUT_SECONDS - 60 = 40s
        writeFixture("ldapadd.advance", "50");

        ScriptResult result = runScript(100, EAGER);

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(ldapAddClocks()).containsExactly(0);
        List<String> adds = ldapAdds();
        assertThat(adds).hasSize(1);
        assertTaskLdif(adds.get(0), "dc=example,dc=com", "9");
        assertThat(result.stdout().lines().filter(line -> line.startsWith("Re-issuing"))).hasSize(1);
        assertThat(result.stderr()).contains("TIMEOUT after 100s").contains("     1 time(s); a clean still running must be aborted first)");
    }

    @Test
    void testPollThatStartedBeforeTheTimeoutAndEndedAfterItIsFollowedByAnotherPollThatSeesTheTaskFinished() throws Exception {
        // the task runs at the poll that starts at 50s; the poll takes until 62s; the poll after it, at 72s, finds nothing
        writeRunningTask(CLEANALLRUV_CONTAINER, 60);
        writeFixture("ldapsearch.slow.from", "50");
        writeFixture("ldapsearch.slow.by", "12");

        ScriptResult result = runScript(60);

        assertThat(result.exitCode()).isZero();
        List<Integer> expectedWaiting = new ArrayList<>(pollTimes(0, 40));
        expectedWaiting.add(62);
        assertThat(waitingElapsed(result.stdout())).isEqualTo(expectedWaiting);
        assertThat(result.stdout()).contains("SUCCESS").contains("after 72s");
        assertNoMarker(result);
    }

    @Test
    void testPollThatStartedBeforeTheTimeoutAndEndedAfterItIsFollowedByAnotherPollThatTimesOutWithItsEndTime() throws Exception {
        writeRunningTask(CLEANALLRUV_CONTAINER, 100000);
        writeFixture("ldapsearch.slow.from", "50");
        writeFixture("ldapsearch.slow.by", "12");

        ScriptResult result = runScript(60);

        assertThat(result.exitCode()).isEqualTo(1);
        List<Integer> expectedWaiting = new ArrayList<>(pollTimes(0, 40));
        expectedWaiting.add(62);
        assertThat(waitingElapsed(result.stdout())).isEqualTo(expectedWaiting);
        assertTimeoutMarkerLine(result);
        assertThat(result.stderr()).contains("TIMEOUT after 72s waiting for FreeIPA replication cleanup");
        assertThat(result.stdout()).doesNotContain("SUCCESS");
    }

    // ---------------------------------------------------------------- the password

    @Test
    void testPasswordNeverAppearsInOutputOnReCleanFailedAddDeleteAndTimeout() throws Exception {
        writeRuv(leftoverEntry());
        writeAgreements(agreementDn(Suffix.IPA));
        writeFixture("delete.noop", "");
        writeFixture("ldapadd.fail", "1000");

        ScriptResult result = runScript(90, Map.of("FPW", DISTINCT_FPW, GRACE_ENV, "0", SETTLE_ENV, "0"));

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(ldapAdds()).hasSize(3);
        assertThat(result.stdout()).contains("Re-issuing CleanAllRUV").contains(RETRY_MESSAGE)
                .contains("Removing lingering replication agreement");
        assertTimeoutMarkerLine(result);
        assertThat(Files.readAllLines(fixtureDir.resolve("passwords.log"))).isNotEmpty().allMatch(DISTINCT_FPW::equals);
        assertThat(result.stdout()).doesNotContain(DISTINCT_FPW);
        assertThat(result.stderr()).doesNotContain(DISTINCT_FPW);
    }

    // ---------------------------------------------------------------- the bind

    @Test
    void testLocalServerIsBoundOverLdapiWithoutPasswordForSearchDeleteAndAdd() throws Exception {
        writeRuv(leftoverEntry());
        writeAgreements(agreementDn(Suffix.IPA));
        writeFixture("delete.noop", "");

        ScriptResult result = runScript(60, Map.of("FPW", DISTINCT_FPW, REALM_ENV, REALM, GRACE_ENV, "0", SETTLE_ENV, "0"));

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(ldapAdds()).isNotEmpty();
        assertThat(result.stdout().lines().filter(line -> line.startsWith("Binding to"))).containsExactly(LDAPI_BINDING_LINE);
        List<String> searches = argvLog("ldapsearch");
        List<String> deletes = argvLog("ldapdelete");
        List<String> adds = argvLog("ldapadd");
        assertThat(searches).isNotEmpty().allSatisfy(line -> assertThat(line).startsWith("-o ldif-wrap=no -LLL " + LDAPI_BIND + " -b "));
        assertThat(deletes).isNotEmpty().containsOnly(LDAPI_BIND + " " + agreementDn(Suffix.IPA));
        assertThat(adds).isNotEmpty().containsOnly(LDAPI_BIND);
        List<String> all = new ArrayList<>(searches);
        all.addAll(deletes);
        all.addAll(adds);
        assertThat(all).allSatisfy(line -> {
            assertThat(List.of(line.split(" "))).doesNotContain("-x", "-D", "-w");
            assertThat(line).doesNotContain(DISTINCT_FPW);
        });
        assertThat(fixtureDir.resolve("passwords.log")).doesNotExist();
        assertThat(result.stdout()).doesNotContain(DISTINCT_FPW);
        assertThat(result.stderr()).doesNotContain(DISTINCT_FPW);
    }

    @Test
    void testRemoteServerIsBoundWithThePasswordEvenWhenARealmIsGiven() throws Exception {
        writeRuv(leftoverEntry());
        writeAgreements(agreementDn(Suffix.IPA));
        writeFixture("delete.noop", "");

        ScriptResult result = runScript(60, Map.of("FPW", DISTINCT_FPW, "LDAP_URI", REMOTE_URI, REALM_ENV, REALM,
                GRACE_ENV, "0", SETTLE_ENV, "0"));

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(ldapAdds()).isNotEmpty();
        assertThat(result.stdout().lines().filter(line -> line.startsWith("Binding to")))
                .containsExactly("Binding to " + REMOTE_URI + " as cn=Directory Manager");
        String passwordBind = "-H " + REMOTE_URI + " -x -D cn=Directory Manager -w " + DISTINCT_FPW;
        assertThat(argvLog("ldapsearch")).isNotEmpty()
                .allSatisfy(line -> assertThat(line).startsWith("-o ldif-wrap=no -LLL " + passwordBind + " -b "));
        assertThat(argvLog("ldapdelete")).isNotEmpty().containsOnly(passwordBind + " " + agreementDn(Suffix.IPA));
        assertThat(argvLog("ldapadd")).isNotEmpty().containsOnly(passwordBind);
        assertThat(Files.readAllLines(fixtureDir.resolve("passwords.log"))).isNotEmpty().allMatch(DISTINCT_FPW::equals);
        assertThat(result.stdout() + result.stderr()).doesNotContain("ldapi://").doesNotContain(DISTINCT_FPW);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "ldap://localhost"})
    void testLocalServerWithoutARealmIsBoundWithThePasswordAndTheBindingLineNamesNoPassword(String ldapUri) throws Exception {
        Map<String, String> env = ldapUri.isEmpty() ? Map.of("FPW", DISTINCT_FPW, REALM_ENV, "")
                : Map.of("FPW", DISTINCT_FPW, REALM_ENV, "", "LDAP_URI", ldapUri);

        ScriptResult result = runScript(600, env);

        assertThat(result.exitCode()).isZero();
        assertThat(result.stdout().lines().filter(line -> line.startsWith("Binding to"))).containsExactly(PASSWORD_BINDING_LINE);
        assertThat(argvLog("ldapsearch")).isNotEmpty()
                .allSatisfy(line -> assertThat(line).startsWith("-o ldif-wrap=no -LLL -H ldap://localhost -x -D cn=Directory Manager -w "
                        + DISTINCT_FPW + " -b "));
        assertThat(result.stdout() + result.stderr()).doesNotContain(DISTINCT_FPW).doesNotContain("ldapi://");
    }

    @Test
    void testRealmWithSeveralDotsIsMappedToTheSocketOfItsInstanceWithEveryDotReplaced() throws Exception {

        ScriptResult result = runScript(600, Map.of("FPW", DISTINCT_FPW, REALM_ENV, "DEV.EXAMPLE.COM"));

        assertThat(result.exitCode()).isZero();
        assertThat(result.stdout().lines().filter(line -> line.startsWith("Binding to")))
                .containsExactly("Binding to ldapi://%2Frun%2Fslapd-DEV-EXAMPLE-COM.socket as root (SASL EXTERNAL)");
        assertThat(argvLog("ldapsearch")).isNotEmpty().allSatisfy(line -> assertThat(line)
                .startsWith("-o ldif-wrap=no -LLL -H ldapi://%2Frun%2Fslapd-DEV-EXAMPLE-COM.socket -Q -Y EXTERNAL -b "));
        assertThat(result.stdout() + result.stderr()).doesNotContain(DISTINCT_FPW);
    }

    @Test
    void testTimeoutHintShowsTheLdapiSearchWithoutAPasswordForTheLocalServer() throws Exception {
        writeRunningTask(CLEANALLRUV_CONTAINER, 100000);

        ScriptResult result = runScript(30, Map.of(REALM_ENV, REALM));

        assertThat(result.exitCode()).isEqualTo(1);
        assertTimeoutMarkerLine(result);
        assertThat(result.stderr())
                .contains("  1. On ldap://localhost inspect 'cn=cleanallruv,cn=tasks,cn=config' for stuck tasks:\n" + LDAPI_HINT
                        + "         -b 'cn=cleanallruv,cn=tasks,cn=config' -s sub '(objectclass=*)'\n")
                .doesNotContain("<password>")
                .doesNotContain(" -x ")
                .doesNotContain(" -w ");
    }

    // ----------------------------------------------------------------

    private static void assertTimeoutMarkerLine(ScriptResult result) {
        assertThat(result.stderr()).contains(MARKER);
        assertThat(result.stderr().lines().filter(line -> TIMEOUT_LINE.matcher(line).find()).toList()).hasSize(1);
    }

    private static void assertNoMarker(ScriptResult result) {
        assertThat(result.stdout()).doesNotContain(MARKER);
        assertThat(result.stderr()).doesNotContain(MARKER);
    }

    private static void assertTaskLdif(String ldif, String suffix, String replicaId) {
        List<String> lines = ldif.lines().toList();
        Matcher matcher = TASK_CN.matcher(ldif);
        assertThat(matcher.find()).as("task cn in %s", ldif).isTrue();
        assertThat(matcher.group(2)).isEqualTo(replicaId);
        assertThat(lines).contains(
                "dn: cn=" + matcher.group(1) + ",cn=cleanallruv,cn=tasks,cn=config",
                "objectclass: top",
                "objectclass: extensibleObject",
                "replica-base-dn: " + suffix,
                "replica-id: " + replicaId,
                "replica-force-cleaning: yes");
    }

    private static String taskCn(String ldif) {
        Matcher matcher = TASK_CN.matcher(ldif);
        assertThat(matcher.find()).as("task cn in %s", ldif).isTrue();
        return matcher.group(1);
    }

    private static String containerOf(String name) {
        return "cleanallruv".equals(name) ? CLEANALLRUV_CONTAINER : ABORT_CONTAINER;
    }

    private static String lineContaining(String output, String text) {
        return output.lines().filter(line -> line.contains(text)).findFirst().orElseThrow(() -> new AssertionError(text + " in " + output));
    }

    /**
     * The elapsed times of the "Waiting" lines, i.e. of the polls that did not end the run.
     */
    private static List<Integer> waitingElapsed(String stdout) {
        List<Integer> elapsed = new ArrayList<>();
        for (String line : stdout.lines().toList()) {
            Matcher matcher = WAITING.matcher(line);
            if (matcher.find()) {
                elapsed.add(Integer.parseInt(matcher.group(1)));
            }
        }
        return elapsed;
    }

    /**
     * The number of "Re-issuing" lines printed in each poll that has a "Waiting" line, by the elapsed time of that poll.
     */
    private static Map<Integer, Integer> addsPerPoll(String stdout) {
        Map<Integer, Integer> adds = new TreeMap<>();
        int count = 0;
        for (String line : stdout.lines().toList()) {
            if (line.startsWith("Re-issuing CleanAllRUV")) {
                count++;
            }
            Matcher matcher = WAITING.matcher(line);
            if (matcher.find()) {
                if (count > 0) {
                    adds.put(Integer.parseInt(matcher.group(1)), count);
                }
                count = 0;
            }
        }
        return adds;
    }

    private static List<Integer> pollTimes(int first, int last) {
        return IntStream.rangeClosed(0, (last - first) / 10).map(i -> first + i * 10).boxed().toList();
    }

    private static int expectedStagger(String host, int pollInterval) throws IOException, InterruptedException {
        Process process = new ProcessBuilder("bash", "-c", "printf '%s' \"$1\" | cksum | cut -d' ' -f1", "bash", host)
                .redirectErrorStream(true).start();
        String checksum = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
        process.waitFor();
        return (int) (Long.parseLong(checksum) % 3) * pollInterval;
    }

    private List<Integer> ldapAddClocks() throws IOException {
        List<Integer> clocks = new ArrayList<>();
        for (int i = 1; Files.exists(fixtureDir.resolve("ldapadd." + i + ".clock")); i++) {
            clocks.add(Integer.parseInt(Files.readString(fixtureDir.resolve("ldapadd." + i + ".clock"), StandardCharsets.UTF_8).trim()));
        }
        return clocks;
    }

    private List<String> ldapAdds() throws IOException {
        List<String> adds = new ArrayList<>();
        for (int i = 1; Files.exists(fixtureDir.resolve("ldapadd." + i + ".ldif")); i++) {
            adds.add(Files.readString(fixtureDir.resolve("ldapadd." + i + ".ldif"), StandardCharsets.UTF_8));
        }
        return adds;
    }

    private List<String> ldapSearchLog() throws IOException {
        return Files.readAllLines(fixtureDir.resolve("ldapsearch.log"));
    }

    /**
     * The arguments of every call of the stub (ldapsearch, ldapadd, ldapdelete), one line per call, separated by single spaces.
     */
    private List<String> argvLog(String command) throws IOException {
        return Files.readAllLines(fixtureDir.resolve("argv." + command + ".log"));
    }

    private List<String> timeoutLog() throws IOException {
        return Files.readAllLines(fixtureDir.resolve("timeout.log"));
    }

    private static Map<String, String> mergedEnv(Map<String, String> first, Map<String, String> second) {
        Map<String, String> merged = new HashMap<>(first);
        merged.putAll(second);
        return merged;
    }

    private ScriptResult runScript(int timeoutSeconds) throws IOException, InterruptedException {
        return runScript(timeoutSeconds, Map.of());
    }

    private ScriptResult runScript(int timeoutSeconds, Map<String, String> extraEnv, String... unsetVariables)
            throws IOException, InterruptedException {
        assertThat(SCRIPT).exists();
        File stdoutFile = fixtureDir.resolve("script.stdout").toFile();
        File stderrFile = fixtureDir.resolve("script.stderr").toFile();
        ProcessBuilder processBuilder = new ProcessBuilder("bash", SCRIPT.toAbsolutePath().toString());
        Map<String, String> env = processBuilder.environment();
        env.put("PATH", binDir + File.pathSeparator + System.getenv("PATH"));
        env.put("FPW", "secret");
        env.put("TARGET_HOSTS", REMOVED_HOST);
        env.put("TIMEOUT_SECONDS", String.valueOf(timeoutSeconds));
        env.put("POLL_INTERVAL_SECONDS", "10");
        env.put(STUB_FIXTURES_ENV, fixtureDir.toAbsolutePath().toString());
        env.put(STAGGER_ENV, "0");
        // without a REALM the script binds with the password, so the result does not depend on a REALM of the build machine
        env.remove(REALM_ENV);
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

    /**
     * A task is running under the container until the fake clock reaches {@code untilSeconds}.
     */
    private void writeRunningTask(String container, int untilSeconds) throws IOException {
        writeFixture((CLEANALLRUV_CONTAINER.equals(container) ? "cleanallruv" : "abort") + ".until", String.valueOf(untilSeconds));
    }

    private void writeRuv(String... replicaEntries) throws IOException {
        writeFixture("ruv.ldif", String.join("", replicaEntries));
    }

    /**
     * The RUV search number {@code poll} (the poll at (poll - 1) * 10s) serves the given output and exits with the given code.
     */
    private void writeRuvPoll(int poll, String ldif, int exitCode) throws IOException {
        writeFixture("ruv." + poll + ".ldif", ldif);
        writeFixture("ruv." + poll + ".rc", String.valueOf(exitCode));
    }

    private void writeAgreements(String dn) throws IOException {
        writeFixture("agreements.ldif", "dn: " + dn + "\nnsDS5ReplicaHost: " + REMOVED_HOST + "\n\n");
    }

    private static String agreementDn(Suffix suffix) {
        return "cn=meTo" + REMOVED_HOST + ",cn=replica,cn=" + suffix.escapedDn + ",cn=mapping tree,cn=config";
    }

    private static String leftoverEntry() {
        return replicaEntry(Suffix.CA, element(3, LIVE_HOST), element(8, REMOVED_HOST));
    }

    private static String unreadableSuffix(String replicaEntry) {
        return replicaEntry.replaceAll("nsDS5ReplicaRoot: .*", "nsDS5ReplicaRoot:: bz1pcGFjYQ==");
    }

    private static String element(int replicaId, String host) {
        return "{replica " + replicaId + " ldap://" + host + ":389} 6501a0b3000000040000 6501b0b3000000040000";
    }

    private static String marker(String attribute, int replicaId, Suffix suffix) {
        return attribute + ": " + replicaId + ":6b07aa39000300080000:yes:1:" + suffix.dn;
    }

    private static String replicaEntry(Suffix suffix, String... ruvElements) {
        return replicaEntry(suffix, List.of(), ruvElements);
    }

    private static String replicaEntry(Suffix suffix, List<String> extraAttributes, String... ruvElements) {
        List<String> lines = new ArrayList<>();
        lines.add("dn: cn=replica,cn=" + suffix.escapedDn + ",cn=mapping tree,cn=config");
        lines.add("nsDS5ReplicaRoot: " + suffix.dn);
        lines.addAll(extraAttributes);
        for (String ruvElement : ruvElements) {
            lines.add("nsds50ruv: " + ruvElement);
        }
        return String.join("\n", lines) + "\n\n";
    }

    private enum Suffix {
        IPA("dc=example,dc=com", "dc\\3Dexample\\2Cdc\\3Dcom"),
        CA("o=ipaca", "o\\3Dipaca");

        private final String dn;

        private final String escapedDn;

        Suffix(String dn, String escapedDn) {
            this.dn = dn;
            this.escapedDn = escapedDn;
        }
    }

    private record ScriptResult(int exitCode, String stdout, String stderr) {
    }
}
