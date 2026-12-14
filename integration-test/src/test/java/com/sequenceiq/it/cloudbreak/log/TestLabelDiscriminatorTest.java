package com.sequenceiq.it.cloudbreak.log;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.spi.MDCAdapter;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.joran.JoranConfigurator;
import ch.qos.logback.classic.spi.LoggingEvent;
import ch.qos.logback.classic.util.LogbackMDCAdapter;
import ch.qos.logback.core.joran.spi.JoranException;
import ch.qos.logback.core.status.Status;

class TestLabelDiscriminatorTest {

    private static final String TEST_LABEL = "testlabel";

    private static final String DEFAULT_LABEL = "spring";

    private static final String LONG_TEST_LABEL = "FreeIpaMarketplaceUpgradeTests.testHAFreeIpaFromVHDToMarketplaceImageUpgrade";

    @TempDir
    private Path logPath;

    private LoggerContext loggerContext;

    private TestLabelDiscriminator underTest;

    @BeforeEach
    void setUp() {
        underTest = new TestLabelDiscriminator();
        underTest.setKey(TEST_LABEL);
        underTest.setDefaultValue(DEFAULT_LABEL);
        underTest.start();
    }

    @AfterEach
    void tearDown() {
        if (loggerContext != null) {
            loggerContext.stop();
        }
    }

    @Test
    void testStartsWhenKeyAndDefaultValueAreSet() {
        assertThat(underTest.isStarted()).isTrue();
    }

    @Test
    void testDoesNotStartAndReportsEveryMissingProperty() {
        TestLabelDiscriminator unconfigured = new TestLabelDiscriminator();
        unconfigured.setContext(new LoggerContext());

        unconfigured.start();

        assertThat(unconfigured.isStarted()).isFalse();
        assertThat(errorMessages(unconfigured))
                .containsExactly("The \"Key\" property must be set", "The \"DefaultValue\" property must be set");
    }

    @Test
    void testDoesNotStartWithBlankKey() {
        TestLabelDiscriminator blankKey = new TestLabelDiscriminator();
        blankKey.setContext(new LoggerContext());
        blankKey.setKey(" ");
        blankKey.setDefaultValue(DEFAULT_LABEL);

        blankKey.start();

        assertThat(blankKey.isStarted()).isFalse();
        assertThat(errorMessages(blankKey)).containsExactly("The \"Key\" property must be set");
    }

    @Test
    void testSuiteLogOfTestWithLabelLongerThan64CharactersIsWrittenIntoItsOwnFile() throws Exception {
        Logger logger = configureLogbackFromIntegrationTestConfig();

        MDCAdapter mdc = loggerContext.getMDCAdapter();

        mdc.put(TEST_LABEL, LONG_TEST_LABEL);
        logger.info("log line of the long named test");
        mdc.remove(TEST_LABEL);
        logger.info("log line without test label");
        loggerContext.stop();

        assertThat(suiteLogFileNames())
                .anySatisfy(name -> assertThat(name).startsWith(LONG_TEST_LABEL + '-').endsWith(".log"))
                .anySatisfy(name -> assertThat(name).startsWith(DEFAULT_LABEL + '-').endsWith(".log"));
        Path longLabelLog = suiteLogDir().resolve(suiteLogFileNames().stream().filter(name -> name.startsWith(LONG_TEST_LABEL)).findFirst().orElseThrow());
        assertThat(Files.readString(longLabelLog)).contains("log line of the long named test").doesNotContain("log line without test label");
    }

    @Test
    void testLabelIsKeptAsItIs() {
        assertThat(underTest.getDiscriminatingValue(eventWithLabel(LONG_TEST_LABEL))).isEqualTo(LONG_TEST_LABEL);
        assertThat(underTest.getDiscriminatingValue(eventWithLabel("Purge: SdxUpgradeTests"))).isEqualTo("Purge: SdxUpgradeTests");
        assertThat(underTest.getDiscriminatingValue(eventWithLabel("init of SdxUpgradeTests"))).isEqualTo("init of SdxUpgradeTests");
    }

    @Test
    void testDefaultValueIsUsedWithoutLabel() {
        assertThat(underTest.getDiscriminatingValue(eventWithLabel(null))).isEqualTo(DEFAULT_LABEL);
        assertThat(underTest.getDiscriminatingValue(eventWithLabel(" "))).isEqualTo(DEFAULT_LABEL);
    }

    @Test
    void testPathCharactersAreReplaced() {
        assertThat(underTest.getDiscriminatingValue(eventWithLabel("../../etc/passwd"))).isEqualTo("_._.._etc_passwd");
        assertThat(underTest.getDiscriminatingValue(eventWithLabel("a\\b${c}[d](e)|f?g*h+i%j@k,l\nm"))).isEqualTo("a_b__c__d__e__f_g_h_i_j_k_l_m");
    }

    @Test
    void testTooLongLabelIsTruncated() {
        String label = "a".repeat(TestLabelDiscriminator.MAX_LABEL_LENGTH + 50);

        assertThat(underTest.getDiscriminatingValue(eventWithLabel(label))).isEqualTo("a".repeat(TestLabelDiscriminator.MAX_LABEL_LENGTH));
    }

    private Logger configureLogbackFromIntegrationTestConfig() throws IOException, JoranException {
        loggerContext = new LoggerContext();
        loggerContext.setMDCAdapter(new LogbackMDCAdapter());
        loggerContext.start();
        loggerContext.putProperty("LOG_PATH", logPath.toString());
        JoranConfigurator configurator = new JoranConfigurator();
        configurator.setContext(loggerContext);
        try (InputStream config = getClass().getResourceAsStream("/logback.xml")) {
            configurator.doConfigure(config);
        }
        return loggerContext.getLogger(TestLabelDiscriminatorTest.class);
    }

    private Path suiteLogDir() {
        return logPath.resolve("suites_log");
    }

    private List<String> suiteLogFileNames() throws IOException {
        try (Stream<Path> files = Files.list(suiteLogDir())) {
            return files.map(file -> file.getFileName().toString()).toList();
        }
    }

    private List<String> errorMessages(TestLabelDiscriminator discriminator) {
        return discriminator.getContext().getStatusManager().getCopyOfStatusList().stream()
                .filter(status -> status.getLevel() == Status.ERROR)
                .map(Status::getMessage)
                .toList();
    }

    private LoggingEvent eventWithLabel(String label) {
        LoggingEvent event = new LoggingEvent();
        event.setMDCPropertyMap(label == null ? Map.of() : Map.of(TEST_LABEL, label));
        return event;
    }
}
