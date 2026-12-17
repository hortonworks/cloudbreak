package com.sequenceiq.cloudbreak.orchestrator.salt;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import jakarta.annotation.PostConstruct;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.yaml.snakeyaml.Yaml;

import com.google.common.collect.ArrayListMultimap;
import com.google.common.collect.Multimap;
import com.sequenceiq.cloudbreak.util.FileReaderUtils;

@Component
public class SaltErrorResolver {

    private static final Logger LOGGER = LoggerFactory.getLogger(SaltErrorResolver.class);

    private static final String STDERR_CAUSE_PLACEHOLDER = "{stderrCause}";

    private static final String COMMENT_CAUSE_PLACEHOLDER = "{commentCause}";

    private static final String LIST_ITEM_PREFIX = "- ";

    private static final String ERROR_LINE_PREFIX = "Error:";

    private static final String TRACEBACK_MARKER = "Traceback (most recent call last):";

    private static final int MAX_CAUSE_LENGTH = 500;

    private static final Pattern STDERR_ERROR_LINE_PATTERN = Pattern.compile("^(?:(?:\\w+\\.)+\\w+|\\w*(?:Error|Exception)): (.+)$", Pattern.MULTILINE);

    private Map<String, String> errorMessages;

    private List<String> commandsWithStderrFailures;

    private String resolveErrorMessage(Map<String, String> errors) {
        String name = errors.get("Name");
        Optional<String> found = errorMessages.keySet().stream().filter(name::contains).findFirst();
        if (found.isPresent()) {
            return replaceCauses(errorMessages.get(found.get()), errors);
        } else {
            found = commandsWithStderrFailures.stream().filter(name::contains).findFirst();
            if (found.isPresent() && errors.containsKey("Stderr")) {
                return errors.get("Stderr");
            }
        }
        return "Failed to execute: " + errors;
    }

    private String replaceCauses(String errorMessage, Map<String, String> errors) {
        String result = errorMessage;
        if (result.contains(STDERR_CAUSE_PLACEHOLDER)) {
            String cause = getCauseErrorLine(errors.get("Stderr"))
                    .map(errorLine -> "Cause: " + errorLine)
                    .orElse("");
            result = result.replace(STDERR_CAUSE_PLACEHOLDER, cause);
        }
        if (result.contains(COMMENT_CAUSE_PLACEHOLDER)) {
            String cause = getCommentCause(errors.get("Comment"))
                    .map(commentCause -> "Cause: " + commentCause)
                    .orElse("");
            result = result.replace(COMMENT_CAUSE_PLACEHOLDER, cause);
        }
        return result.strip();
    }

    /**
     * Extracts the cause from a Salt state comment. The comment is split into "- " list items (or taken as a single unit if there are none) and per unit
     * the first match wins: "Error:" lines (with their deeper indented details if empty), the last line of a Python traceback, the last line of the item
     * (or the whole collapsed comment). The distinct unit causes are joined with "; " and truncated to {@value #MAX_CAUSE_LENGTH} characters.
     */
    private Optional<String> getCommentCause(String comment) {
        if (comment == null || comment.isBlank()) {
            return Optional.empty();
        }
        List<List<CommentLine>> items = splitCommentItems(comment);
        List<String> unitCauses = items.isEmpty()
                ? List.of(getUnitCause(toLines(comment), false))
                : items.stream().map(item -> getUnitCause(item, true)).toList();
        String cause = unitCauses.stream()
                .filter(unitCause -> !unitCause.isBlank())
                .distinct()
                .collect(Collectors.joining("; "));
        if (cause.isBlank()) {
            return Optional.empty();
        }
        return Optional.of(cause.length() > MAX_CAUSE_LENGTH ? cause.substring(0, MAX_CAUSE_LENGTH) + "..." : cause);
    }

    private List<CommentLine> toLines(String comment) {
        return comment.lines()
                .filter(line -> !line.isBlank())
                .map(line -> new CommentLine(line.length() - line.stripLeading().length(), line.strip()))
                .toList();
    }

    /**
     * Splits the comment into list items. An item starts with a "- " line and continues with the lines indented deeper than its dash,
     * including deeper indented "- " lines. Blank lines are skipped, the lines keep their indentation.
     */
    private List<List<CommentLine>> splitCommentItems(String comment) {
        List<List<CommentLine>> items = new ArrayList<>();
        List<CommentLine> currentItem = null;
        int dashColumn = 0;
        for (CommentLine line : toLines(comment)) {
            boolean deeperThanDash = currentItem != null && line.indent() > dashColumn;
            if (deeperThanDash) {
                currentItem.add(line);
            } else if (line.text().startsWith(LIST_ITEM_PREFIX)) {
                currentItem = new ArrayList<>();
                currentItem.add(line);
                items.add(currentItem);
                dashColumn = line.indent();
            } else {
                currentItem = null;
            }
        }
        return items;
    }

    private String getUnitCause(List<CommentLine> unit, boolean listItem) {
        List<String> errorCauses = getErrorLineCauses(unit);
        if (errorCauses != null) {
            return String.join("; ", errorCauses);
        }
        if (unit.stream().anyMatch(line -> line.text().contains(TRACEBACK_MARKER))) {
            return unit.getLast().text();
        }
        if (listItem) {
            return stripListPrefix(unit.getLast().text());
        }
        return unit.stream().map(CommentLine::text).collect(Collectors.joining(" ")).replaceAll("\\s+", " ");
    }

    /**
     * Returns the causes of the "Error:" lines of the unit (without the empty ones) or null if the unit has no "Error:" line.
     */
    private List<String> getErrorLineCauses(List<CommentLine> unit) {
        List<String> causes = new ArrayList<>();
        boolean found = false;
        for (int i = 0; i < unit.size(); i++) {
            CommentLine line = unit.get(i);
            String text = stripListPrefix(line.text());
            if (text.startsWith(ERROR_LINE_PREFIX)) {
                found = true;
                String inlineCause = text.substring(ERROR_LINE_PREFIX.length()).strip();
                String cause = inlineCause.isEmpty() ? getDetailsBelow(unit, i) : inlineCause;
                if (!cause.isBlank()) {
                    causes.add(cause);
                }
            }
        }
        return found ? causes : null;
    }

    private String getDetailsBelow(List<CommentLine> unit, int errorLineIndex) {
        int errorIndent = unit.get(errorLineIndex).indent();
        List<String> details = new ArrayList<>();
        for (int i = errorLineIndex + 1; i < unit.size() && unit.get(i).indent() > errorIndent; i++) {
            String detail = stripListPrefix(unit.get(i).text());
            if (!detail.isBlank()) {
                details.add(detail);
            }
        }
        return String.join("; ", details);
    }

    private String stripListPrefix(String text) {
        return text.startsWith(LIST_ITEM_PREFIX) ? text.substring(LIST_ITEM_PREFIX.length()).strip() : text;
    }

    private Optional<String> getCauseErrorLine(String stderr) {
        if (stderr == null) {
            return Optional.empty();
        }
        List<String> errorLines = STDERR_ERROR_LINE_PATTERN.matcher(stderr).results()
                .map(errorLineMatch -> errorLineMatch.group(1).strip())
                .toList();
        if (errorLines.isEmpty()) {
            return Optional.empty();
        }
        String lastErrorLine = errorLines.getLast();
        if (errorLines.size() > 1) {
            String previousErrorLine = errorLines.get(errorLines.size() - 2);
            if (lastErrorLine.endsWith(previousErrorLine)) {
                return Optional.of(previousErrorLine);
            }
        }
        return Optional.of(lastErrorLine);
    }

    private String resolveMessageIfAvailable(Map<String, String> value) {
        if (value.containsKey("Name")) {
            return resolveErrorMessage(value);
        }
        if (value.size() == 1) {
            return value.values().iterator().next();
        }
        return value.toString();
    }

    @PostConstruct
    public void init() {
        try {
            String file = FileReaderUtils.readFileFromClasspath("salt/errormessages.yaml");
            errorMessages = new Yaml().load(file);
            LOGGER.info("Error messages for salt: {}", errorMessages);
            file = FileReaderUtils.readFileFromClasspath("salt/stderrcommands.yaml");
            commandsWithStderrFailures = new Yaml().load(file);
            LOGGER.info("Salt commands that will pull the failure from stderr: {}", commandsWithStderrFailures);
        } catch (IOException e) {
            throw new RuntimeException("Can't load salt error messsages", e);
        }
    }

    public Multimap<String, String> resolveErrorMessages(Multimap<String, Map<String, String>> missingNodesWithReason) {
        LOGGER.info("Original missing nodes: {}", missingNodesWithReason);
        Multimap<String, String> missingTargetsWithReplacedReasons = ArrayListMultimap.create();
        missingNodesWithReason.entries().forEach(entry -> {
            String value = resolveMessageIfAvailable(entry.getValue());
            missingTargetsWithReplacedReasons.put(entry.getKey(), value);
        });
        LOGGER.info("Missing nodes after replace: {}", missingTargetsWithReplacedReasons);
        return missingTargetsWithReplacedReasons;
    }

    private record CommentLine(int indent, String text) {
    }

}
