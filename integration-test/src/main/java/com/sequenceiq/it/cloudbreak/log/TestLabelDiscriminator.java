package com.sequenceiq.it.cloudbreak.log;

import java.util.Map;

import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.sift.AbstractDiscriminator;

/**
 * Splits the integration test log into one file per test label, see {@code logback.xml}.
 * <p>
 * Logback's own {@code MDCBasedDiscriminator} rejects MDC values longer than 64 characters and logs them into the default file instead,
 * which made the suite log of every test whose {@code Class.method} label is longer than that disappear (e.g.
 * {@code FreeIpaMarketplaceUpgradeTests.testHAFreeIpaFromVHDToMarketplaceImageUpgrade}). The labels are built from our own class and method names,
 * so this discriminator accepts them up to a length that is safe as a file name, and only replaces the characters that could change the path.
 */
public class TestLabelDiscriminator extends AbstractDiscriminator<ILoggingEvent> {
    /**
     * File names are limited to 255 bytes on the usual file systems, the appender adds a {@code -yyyyMMdd.log} suffix to the label.
     */
    public static final int MAX_LABEL_LENGTH = 200;

    /**
     * The same characters logback's {@code MDCBasedDiscriminator} rejects, so the existing file names do not change.
     */
    private static final String FORBIDDEN_CHARACTERS = "/\\${}[]()|?*+%@,";

    private static final char REPLACEMENT_CHARACTER = '_';

    private String key;

    private String defaultValue;

    /**
     * Starts only with both properties set: the sifting appender refuses to start with a discriminator that is not started.
     */
    @Override
    public void start() {
        int errors = 0;
        if (key == null || key.isBlank()) {
            addError("The \"Key\" property must be set");
            errors++;
        }
        if (defaultValue == null || defaultValue.isBlank()) {
            addError("The \"DefaultValue\" property must be set");
            errors++;
        }
        if (errors == 0) {
            super.start();
        }
    }

    @Override
    public String getDiscriminatingValue(ILoggingEvent event) {
        Map<String, String> mdcMap = event.getMDCPropertyMap();
        String mdcValue = mdcMap == null ? null : mdcMap.get(key);
        return mdcValue == null || mdcValue.isBlank() ? defaultValue : toFileNameSafeLabel(mdcValue);
    }

    String toFileNameSafeLabel(String label) {
        String trimmed = label.strip();
        StringBuilder safeLabel = new StringBuilder(Math.min(trimmed.length(), MAX_LABEL_LENGTH));
        for (int i = 0; i < trimmed.length() && safeLabel.length() < MAX_LABEL_LENGTH; i++) {
            char c = trimmed.charAt(i);
            safeLabel.append(Character.isISOControl(c) || FORBIDDEN_CHARACTERS.indexOf(c) >= 0 ? REPLACEMENT_CHARACTER : c);
        }
        String result = safeLabel.toString();
        return result.startsWith(".") ? REPLACEMENT_CHARACTER + result.substring(1) : result;
    }

    @Override
    public String getKey() {
        return key;
    }

    public void setKey(String key) {
        this.key = key;
    }

    public String getDefaultValue() {
        return defaultValue;
    }

    public void setDefaultValue(String defaultValue) {
        this.defaultValue = defaultValue;
    }
}
