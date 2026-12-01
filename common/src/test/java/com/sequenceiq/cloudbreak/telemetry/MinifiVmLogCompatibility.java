package com.sequenceiq.cloudbreak.telemetry;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import com.sequenceiq.common.api.telemetry.model.VmLog;

/**
 * Finds vm-logs.json entries that Fluentd can tail but the MiNiFi config template (salt-common/salt/minifi/template/config.yml.j2) cannot.
 * The tail-base-directory rule is checked by the validateWildcardPathsGiveLiteralMiNiFiTailBaseDirectory tests of the vm-logs test classes.
 */
public final class MinifiVmLogCompatibility {

    private static final String WILDCARD = "*";

    private static final Pattern GLOB_CHARACTER_PATTERN = Pattern.compile("[*?\\[\\]{}]");

    private static final Pattern UNESCAPED_REGEX_CHARACTER_PATTERN = Pattern.compile("[\\\\^$|+()\\[\\]{}]");

    private static final String CM_COMMAND_TYPE = "cm_command";

    private static final String CM_COMMAND_PROCESS_DIRECTORY = "/var/run/cloudera-scm-agent/process/";

    private static final String CM_COMMAND_STD_LOG_PATH_PART = "/logs/std";

    private MinifiVmLogCompatibility() {
    }

    public static List<String> findIncompatibleEntries(List<VmLog> vmLogs) {
        List<String> incompatibleEntries = new ArrayList<>();
        for (VmLog vmLog : vmLogs) {
            String path = vmLog.getPath();
            if (!path.contains(WILDCARD) && GLOB_CHARACTER_PATTERN.matcher(path).find()) {
                incompatibleEntries.add(describe(vmLog, "a glob without '*' is tailed by MiNiFi as a literal single file"));
            }
            if (path.contains(WILDCARD) && UNESCAPED_REGEX_CHARACTER_PATTERN.matcher(getFileName(path)).find()) {
                incompatibleEntries.add(describe(vmLog, "the file name contains a character that MiNiFi's 'File to Tail' regex does not escape"));
            }
            vmLog.getExcludes().stream()
                    .filter(excludePath -> !isExcludeSupported(path, excludePath))
                    .forEach(excludePath -> incompatibleEntries.add(describe(vmLog, ("the exclude '%s' cannot be turned into MiNiFi's exclusion regex, "
                            + "it must be in the same directory and extend the file name before its first '*'").formatted(excludePath))));
            if (CM_COMMAND_TYPE.equals(vmLog.getType()) && !isCmCommandPathSupported(path)) {
                incompatibleEntries.add(describe(vmLog, "MiNiFi derives the CM command file name prefix from '%s<process>%s*' paths only"
                        .formatted(CM_COMMAND_PROCESS_DIRECTORY, CM_COMMAND_STD_LOG_PATH_PART)));
            }
        }
        incompatibleEntries.addAll(findLabelsCollidingAsProcessorNames(vmLogs));
        return incompatibleEntries;
    }

    private static boolean isExcludeSupported(String path, String excludePath) {
        String fileName = getFileName(path);
        String excludeFileName = getFileName(excludePath);
        if (!getDirectory(path).equals(getDirectory(excludePath)) || !fileName.contains(WILDCARD) || !excludeFileName.contains(WILDCARD)) {
            return false;
        }
        String globPrefix = substringBeforeWildcard(fileName);
        String excludeGlobPrefix = substringBeforeWildcard(excludeFileName);
        return excludeGlobPrefix.length() > globPrefix.length()
                && excludeGlobPrefix.startsWith(globPrefix)
                && !GLOB_CHARACTER_PATTERN.matcher(excludeGlobPrefix).find()
                && substringAfterWildcard(excludeFileName).equals(substringAfterWildcard(fileName));
    }

    private static boolean isCmCommandPathSupported(String path) {
        return path.startsWith(CM_COMMAND_PROCESS_DIRECTORY) && path.contains(CM_COMMAND_STD_LOG_PATH_PART);
    }

    private static List<String> findLabelsCollidingAsProcessorNames(List<VmLog> vmLogs) {
        Map<String, List<String>> labelsByProcessorName = vmLogs.stream()
                .map(VmLog::getLabel)
                .collect(Collectors.groupingBy(label -> label.replace(".", "")));
        return labelsByProcessorName.values().stream()
                .filter(labels -> labels.size() > 1)
                .map(labels -> "labels=%s: MiNiFi removes '.' from the labels for the processor names, so these labels collide".formatted(labels))
                .collect(Collectors.toList());
    }

    private static String describe(VmLog vmLog, String reason) {
        return "label=%s, path=%s: %s".formatted(vmLog.getLabel(), vmLog.getPath(), reason);
    }

    private static String getFileName(String path) {
        return path.substring(path.lastIndexOf('/') + 1);
    }

    private static String getDirectory(String path) {
        return path.substring(0, path.lastIndexOf('/') + 1);
    }

    private static String substringBeforeWildcard(String fileName) {
        return fileName.substring(0, fileName.indexOf(WILDCARD));
    }

    private static String substringAfterWildcard(String fileName) {
        return fileName.substring(fileName.indexOf(WILDCARD) + 1);
    }
}
