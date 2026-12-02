package com.sequenceiq.it.cloudbreak.assertion.storage;

import static java.lang.String.format;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

import jakarta.inject.Inject;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.dyngr.Polling;
import com.dyngr.core.AttemptResults;
import com.dyngr.exception.PollerStoppedException;
import com.dyngr.exception.UserBreakException;
import com.sequenceiq.cloudbreak.auth.crn.Crn;
import com.sequenceiq.cloudbreak.util.VersionComparator;
import com.sequenceiq.common.api.telemetry.model.VmLog;
import com.sequenceiq.common.api.telemetry.response.LoggingResponse;
import com.sequenceiq.common.api.telemetry.response.TelemetryResponse;
import com.sequenceiq.it.cloudbreak.context.TestContext;
import com.sequenceiq.it.cloudbreak.dto.distrox.DistroXTestDto;
import com.sequenceiq.it.cloudbreak.dto.freeipa.FreeIpaTestDto;
import com.sequenceiq.it.cloudbreak.dto.sdx.SdxInternalTestDto;
import com.sequenceiq.it.cloudbreak.exception.TestFailException;
import com.sequenceiq.it.cloudbreak.log.Log;
import com.sequenceiq.it.cloudbreak.microservice.FreeIpaClient;
import com.sequenceiq.it.cloudbreak.util.CloudFunctionality;
import com.sequenceiq.it.cloudbreak.util.ssh.action.SshJClientActions;

@Component
public class ClusterLogsShippingAssertion {

    private static final Logger LOGGER = LoggerFactory.getLogger(ClusterLogsShippingAssertion.class);

    private static final String CLUSTER_LOGS_FOLDER = "cluster-logs";

    private static final String FREEIPA_CLUSTER_TYPE = "freeipa";

    private static final String DATALAKE_CLUSTER_TYPE = "datalake";

    private static final String DATAHUB_CLUSTER_TYPE = "datahub";

    private static final String SALT_LOG_TYPE = "salt";

    private static final String SALT_SENSITIVE_LOGGING_COMPONENT = "SALT";

    private static final String CM_COMMAND_LOG_TYPE = "cm_command";

    private static final String CM_COMMAND_OBJECT_NAME_PREFIX = "CM_COMMAND-";

    private static final String FOUND_LABEL_MARKER = "SHIPPED_LOG_LABEL:";

    private static final String DISCOVERY_SCRIPT_HEADER = """
            shopt -s nullglob globstar
            check_log() {
                local label="$1" pattern="$2" file exclude
                shift 2
                for file in $pattern; do
                    if [ -f "$file" ] && [ -s "$file" ]; then
                        for exclude in "$@"; do
                            [[ "$file" == $exclude ]] && continue 2
                        done
                        printf '%%s%%s\\n' '%s' "$label"
                        return 0
                    fi
                done
                return 0
            }
            """.formatted(FOUND_LABEL_MARKER);

    private static final int LOG_UPLOAD_INTERVAL_IN_MINUTES = 5;

    private static final int SHIPPING_CHECK_ATTEMPT_NUMBER = 2 * LOG_UPLOAD_INTERVAL_IN_MINUTES + 2;

    private static final int SHIPPING_CHECK_SLEEP_TIME_IN_SECONDS = 60;

    private static final String FREEIPA_LOG_SHIPPING_FIX_VERSION = "2.118.0";

    private static final VersionComparator VERSION_COMPARATOR = new VersionComparator();

    @Inject
    private SshJClientActions sshJClientActions;

    public void validateFreeIpaLogsAreShipped(TestContext testContext, String baseLocation, FreeIpaTestDto freeIpaTestDto) {
        String freeIpaAppVersion = freeIpaTestDto.getResponse().getAppVersion();
        if (isCreatedBeforeFreeIpaLogShippingFix(freeIpaAppVersion)) {
            Log.warn(LOGGER, " Skipping the shipped log check of FreeIPA '%s': it was created by Cloudbreak %s, but only a FreeIPA created by "
                    + "Cloudbreak %s or later ships every log with MiNiFi ", freeIpaTestDto.getResponse().getName(), freeIpaAppVersion,
                    FREEIPA_LOG_SHIPPING_FIX_VERSION);
            return;
        }
        List<String> instanceIps = freeIpaTestDto.getAllInstanceIps();
        List<VmLog> vmLogs = testContext.getMicroserviceClient(FreeIpaClient.class).getDefaultClient(testContext).getDiagnosticsEndpoint().getVmLogs()
                .getLogs();
        String clusterLogsPath = clusterLogsPath(FREEIPA_CLUSTER_TYPE, freeIpaTestDto.getResponse().getName(), freeIpaTestDto.getResponse().getCrn());
        validateLogsAreShipped(testContext, baseLocation, clusterLogsPath, getShippedVmLogs(vmLogs, freeIpaTestDto.getResponse().getTelemetry()),
                instanceIps);
    }

    public void validateDataLakeLogsAreShipped(TestContext testContext, String baseLocation, SdxInternalTestDto dataLakeTestDto) {
        List<String> instanceIps = dataLakeTestDto.getAllInstanceIps();
        String clusterLogsPath = clusterLogsPath(DATALAKE_CLUSTER_TYPE, dataLakeTestDto.getResponse().getName(), dataLakeTestDto.getResponse().getStackCrn());
        List<VmLog> shippedVmLogs = getShippedVmLogs(getClouderaManagerClusterVmLogs(testContext),
                dataLakeTestDto.getResponse().getStackV4Response().getTelemetry());
        validateLogsAreShipped(testContext, baseLocation, clusterLogsPath, shippedVmLogs, instanceIps);
    }

    public void validateDataHubLogsAreShipped(TestContext testContext, String baseLocation, DistroXTestDto dataHubTestDto) {
        List<String> instanceIps = dataHubTestDto.getAllInstanceIps();
        String clusterLogsPath = clusterLogsPath(DATAHUB_CLUSTER_TYPE, dataHubTestDto.getResponse().getName(), dataHubTestDto.getResponse().getCrn());
        List<VmLog> shippedVmLogs = getShippedVmLogs(getClouderaManagerClusterVmLogs(testContext), dataHubTestDto.getResponse().getTelemetry());
        validateLogsAreShipped(testContext, baseLocation, clusterLogsPath, shippedVmLogs, instanceIps);
    }

    private boolean isCreatedBeforeFreeIpaLogShippingFix(String freeIpaAppVersion) {
        return StringUtils.isNotBlank(freeIpaAppVersion) && VERSION_COMPARATOR.compare(() -> StringUtils.substringBefore(freeIpaAppVersion, "-"),
                () -> FREEIPA_LOG_SHIPPING_FIX_VERSION) < 0;
    }

    private List<VmLog> getClouderaManagerClusterVmLogs(TestContext testContext) {
        return testContext.getCloudbreakClient().getDefaultClient(testContext).distroXV1Endpoint().getVmLogs().getLogs();
    }

    private List<VmLog> getShippedVmLogs(List<VmLog> vmLogs, TelemetryResponse telemetry) {
        boolean saltLogsShipped = Optional.ofNullable(telemetry)
                .map(TelemetryResponse::getLogging)
                .map(LoggingResponse::getEnabledSensitiveStorageLogs)
                .orElse(Set.of())
                .contains(SALT_SENSITIVE_LOGGING_COMPONENT);
        return vmLogs.stream()
                .filter(vmLog -> saltLogsShipped || !SALT_LOG_TYPE.equals(vmLog.getType()))
                .toList();
    }

    private void validateLogsAreShipped(TestContext testContext, String baseLocation, String clusterLogsPath, List<VmLog> vmLogs,
            List<String> instanceIps) {
        Map<String, String> objectNamePrefixesByLabel = vmLogs.stream()
                .collect(Collectors.toMap(VmLog::getLabel, this::getObjectNamePrefix));
        Set<String> expectedLabels = findLabelsWithNonEmptyLogFile(vmLogs, instanceIps, clusterLogsPath);
        CloudFunctionality cloudFunctionality = testContext.getCloudProvider().getCloudFunctionality();
        AtomicReference<Set<String>> missingLabels = new AtomicReference<>(expectedLabels);
        AtomicReference<Exception> lastError = new AtomicReference<>();
        Log.when(LOGGER, format(" Waiting for log objects of the labels %s under '%s' at '%s' ", expectedLabels, clusterLogsPath, baseLocation));
        try {
            Polling.stopAfterAttempt(SHIPPING_CHECK_ATTEMPT_NUMBER)
                    .waitPeriodly(SHIPPING_CHECK_SLEEP_TIME_IN_SECONDS, TimeUnit.SECONDS)
                    .stopIfException(false)
                    .run(() -> {
                        List<String> objectFileNames;
                        try {
                            objectFileNames = cloudFunctionality.cloudStorageListObjectNames(baseLocation, clusterLogsPath).stream()
                                    .map(objectName -> StringUtils.substringAfterLast("/" + objectName, "/"))
                                    .toList();
                        } catch (TestFailException e) {
                            LOGGER.error("Log objects could not be listed under '{}' even after retries, not retrying", clusterLogsPath, e);
                            return AttemptResults.breakFor(e);
                        } catch (Exception e) {
                            lastError.set(e);
                            LOGGER.warn("Log objects could not be listed under '{}', retrying", clusterLogsPath, e);
                            return AttemptResults.justContinue();
                        }
                        lastError.set(null);
                        Set<String> notShippedLabels = expectedLabels.stream()
                                .filter(label -> objectFileNames.stream().noneMatch(fileName -> fileName.startsWith(objectNamePrefixesByLabel.get(label))))
                                .collect(Collectors.toCollection(TreeSet::new));
                        missingLabels.set(notShippedLabels);
                        if (notShippedLabels.isEmpty()) {
                            return AttemptResults.finishWith(null);
                        }
                        LOGGER.info("{} log objects are under '{}', but none of them belongs to the labels {} yet; retrying", objectFileNames.size(),
                                clusterLogsPath, notShippedLabels);
                        return AttemptResults.justContinue();
                    });
        } catch (PollerStoppedException e) {
            throw new TestFailException(format("The log files of the labels %s exist on the instances, but no log object has been shipped for them under "
                    + "'%s' at '%s' in %d minutes, last listing error: %s", missingLabels.get(), clusterLogsPath, baseLocation,
                    SHIPPING_CHECK_ATTEMPT_NUMBER * SHIPPING_CHECK_SLEEP_TIME_IN_SECONDS / 60, lastError.get()), e);
        } catch (UserBreakException e) {
            throw new TestFailException(format("Log objects could not be listed under '%s' at '%s', error: %s", clusterLogsPath, baseLocation,
                    e.getCause()), e.getCause());
        }
        Log.then(LOGGER, format(" Log objects of every label with a log file on the instances %s are present under '%s' ", expectedLabels, clusterLogsPath));
    }

    private Set<String> findLabelsWithNonEmptyLogFile(List<VmLog> vmLogs, List<String> instanceIps, String clusterLogsPath) {
        String discoveryScript = vmLogs.stream()
                .map(this::toCheckLogCall)
                .collect(Collectors.joining("\n", DISCOVERY_SCRIPT_HEADER, "\nexit 0\n"));
        String encodedDiscoveryScript = Base64.getEncoder().encodeToString(discoveryScript.getBytes(StandardCharsets.UTF_8));
        String discoveryCommand = format("echo %s | base64 -d | sudo bash", encodedDiscoveryScript);
        Set<String> foundLabels = StreamSupport.stream(sshJClientActions.executeSshCommandOnHosts(instanceIps, discoveryCommand)
                        .requireAllSucceeded("Log file discovery for " + clusterLogsPath).spliterator(), false)
                .flatMap(outcome -> outcome.commandOutput().lines())
                .map(String::strip)
                .filter(line -> line.startsWith(FOUND_LABEL_MARKER))
                .map(line -> StringUtils.removeStart(line, FOUND_LABEL_MARKER))
                .collect(Collectors.toCollection(TreeSet::new));
        if (foundLabels.isEmpty()) {
            throw new TestFailException(format("No non-empty log file of the vm-logs entries has been found on the instances %s of '%s'", instanceIps,
                    clusterLogsPath));
        }
        LOGGER.info("Labels with a non-empty log file on the instances {} of '{}': {}", instanceIps, clusterLogsPath, foundLabels);
        return foundLabels;
    }

    private String toCheckLogCall(VmLog vmLog) {
        return Stream.concat(Stream.of(vmLog.getLabel(), vmLog.getPath()), vmLog.getExcludes().stream())
                .map(this::singleQuote)
                .collect(Collectors.joining(" ", "check_log ", ""));
    }

    private String singleQuote(String argument) {
        return "'" + argument.replace("'", "'\\''") + "'";
    }

    private String getObjectNamePrefix(VmLog vmLog) {
        return CM_COMMAND_LOG_TYPE.equals(vmLog.getType()) ? CM_COMMAND_OBJECT_NAME_PREFIX : vmLog.getLabel() + "-";
    }

    private String clusterLogsPath(String clusterType, String clusterName, String crn) {
        return String.join("/", CLUSTER_LOGS_FOLDER, clusterType, clusterName + "_" + Crn.fromString(crn).getResource());
    }
}
