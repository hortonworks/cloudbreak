package com.sequenceiq.it.cloudbreak.log;

import static org.assertj.core.api.Assertions.assertThat;
import static org.reflections.scanners.Scanners.MethodsAnnotated;
import static org.reflections.scanners.Scanners.SubTypes;

import java.lang.reflect.Modifier;
import java.util.Comparator;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.reflections.Reflections;

import com.sequenceiq.it.cloudbreak.testcase.AbstractMinimalTest;
import com.sequenceiq.it.cloudbreak.testcase.e2e.AbstractE2EWithReusableResourcesTest;

/**
 * The suite logs are split by the "testlabel" MDC value, see {@link TestLabelDiscriminator}. Labels longer than
 * {@link TestLabelDiscriminator#MAX_LABEL_LENGTH} are truncated, so two of them could end up in the same file: this test keeps every label below it.
 * The labels are built the same way as in {@code AbstractMinimalTest}, {@code AbstractE2EWithReusableResourcesTest} and {@code MultiThreadTenantTest}.
 */
class TestLabelLengthTest {

    private static final String TEST_CASE_PACKAGE = "com.sequenceiq.it.cloudbreak.testcase";

    private static Set<String> labels;

    @BeforeAll
    static void collectLabels() {
        Reflections reflections = new Reflections(TEST_CASE_PACKAGE, SubTypes, MethodsAnnotated);
        labels = new TreeSet<>();
        reflections.getMethodsAnnotatedWith(org.testng.annotations.Test.class)
                .forEach(method -> labels.add(method.getDeclaringClass().getSimpleName() + '.' + method.getName()));
        concreteSubTypesOf(reflections, AbstractMinimalTest.class).forEach(testClass -> {
            labels.add("init of " + testClass.getSimpleName());
            labels.add("Purge: " + testClass.getSimpleName());
        });
        concreteSubTypesOf(reflections, AbstractE2EWithReusableResourcesTest.class).forEach(testClass -> {
            labels.add(testClass.getSimpleName() + "_setup");
            labels.add(testClass.getSimpleName() + "_cleanup");
        });
    }

    @Test
    void testEveryTestLabelFitsIntoTheSuiteLogFileName() {
        String tooLongLabels = labels.stream()
                .filter(label -> label.length() > TestLabelDiscriminator.MAX_LABEL_LENGTH)
                .sorted(Comparator.comparingInt(String::length).reversed())
                .map(label -> label + " (" + label.length() + " characters)")
                .collect(Collectors.joining(System.lineSeparator()));

        assertThat(tooLongLabels)
                .as("These test labels are longer than %d characters, their suite logs would be truncated and could share a file. "
                        + "Shorten the test class or method name.", TestLabelDiscriminator.MAX_LABEL_LENGTH)
                .isEmpty();
    }

    @Test
    void testLabelsOfEveryKindAreCollected() {
        assertThat(labels).contains(
                "FreeIpaMarketplaceUpgradeTests.testFreeIpaFromVHDToMPUpgrade",
                "init of FreeIpaMarketplaceUpgradeTests",
                "Purge: FreeIpaMarketplaceUpgradeTests",
                "DistroXDatahubOnSharedDlTest_setup",
                "DistroXDatahubOnSharedDlTest_cleanup",
                "SecretRotationMockTest.testFailedDataLakeSecretRotationRollbackCanBeRestarted");
        assertThat(labels).noneMatch(label -> label.startsWith("init of Abstract") || label.startsWith("Purge: Abstract"));
    }

    private static <T> Set<Class<? extends T>> concreteSubTypesOf(Reflections reflections, Class<T> type) {
        return reflections.getSubTypesOf(type).stream()
                .filter(testClass -> !Modifier.isAbstract(testClass.getModifiers()))
                .collect(Collectors.toSet());
    }
}
