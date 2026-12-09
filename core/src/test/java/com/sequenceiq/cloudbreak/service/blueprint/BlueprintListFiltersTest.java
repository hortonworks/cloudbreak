package com.sequenceiq.cloudbreak.service.blueprint;

import static com.sequenceiq.cloudbreak.api.endpoint.v4.common.ResourceStatus.DEFAULT;
import static com.sequenceiq.cloudbreak.api.endpoint.v4.common.ResourceStatus.SERVICE_MANAGED;
import static com.sequenceiq.cloudbreak.api.endpoint.v4.common.ResourceStatus.USER_MANAGED;
import static java.lang.Boolean.FALSE;
import static java.lang.Boolean.TRUE;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import com.sequenceiq.cloudbreak.api.endpoint.v4.common.ResourceStatus;
import com.sequenceiq.cloudbreak.auth.altus.EntitlementService;
import com.sequenceiq.cloudbreak.common.json.Json;
import com.sequenceiq.cloudbreak.common.runtime.RuntimeVersions;
import com.sequenceiq.cloudbreak.domain.BlueprintFile;
import com.sequenceiq.cloudbreak.domain.view.BlueprintView;
import com.sequenceiq.cloudbreak.service.runtimes.SupportedRuntimes;

@ExtendWith(MockitoExtension.class)
class BlueprintListFiltersTest {

    private static final String ACCOUNT_ID = "accountId";

    private static final String SPARK4_NAME = "7.3.2 - Spark4 Data Engineering";

    private static final String STANDARD_NAME = "7.3.2 - Data Engineering";

    private static final String LAKEHOUSE_OPTIMIZER_NAME = "Lakehouse Optimizer";

    @InjectMocks
    private BlueprintListFilters underTest;

    @Spy
    private SupportedRuntimes supportedRuntimes;

    @Mock
    private EntitlementService entitlementService;

    @BeforeEach
    void setup() {
        RuntimeVersions runtimeVersions = new RuntimeVersions();
        runtimeVersions.setLatest("7.1.0");
        ReflectionTestUtils.setField(supportedRuntimes, "runtimeVersions", runtimeVersions);
    }

    @Test
    void testUserManagedShallBeShown() {
        assertTrue(underTest.isDistroXDisplayed(createBlueprintView(USER_MANAGED, "7.0.0", null)));
        assertTrue(underTest.isDistroXDisplayed(createBlueprintView(USER_MANAGED, "7.1.0", null)));
        assertTrue(underTest.isDistroXDisplayed(createBlueprintView(USER_MANAGED, "7.2.0", null)));

        assertTrue(underTest.isDistroXDisplayed(createBlueprintView(USER_MANAGED, "7.0.0", FALSE)));
        assertTrue(underTest.isDistroXDisplayed(createBlueprintView(USER_MANAGED, "7.1.0", FALSE)));
        assertTrue(underTest.isDistroXDisplayed(createBlueprintView(USER_MANAGED, "7.2.0", FALSE)));
    }

    @Test
    void testDefaultManagedShallBeShownBasedOnVersion() {
        assertTrue(underTest.isDistroXDisplayed(createBlueprintView(DEFAULT, "7.0.0", null)));
        assertTrue(underTest.isDistroXDisplayed(createBlueprintView(DEFAULT, "7.1.0", null)));

        assertFalse(underTest.isDistroXDisplayed(createBlueprintView(DEFAULT, "7.2.0", null)), "Version is newer than supported");
    }

    @Test
    void testDatalakeShallBeShown() {
        assertTrue(underTest.isDistroXDisplayed(createBlueprintView(DEFAULT, "7.0.0", TRUE)));
        assertTrue(underTest.isDistroXDisplayed(createBlueprintView(DEFAULT, "7.1.0", TRUE)));
        assertTrue(underTest.isDistroXDisplayed(createBlueprintView(DEFAULT, "7.2.0", TRUE)));
    }

    @Test
    void testIsLakehouseOptimizer() {
        assertTrue(underTest.isLakehouseOptimizer(createBlueprintFile("cloudera_lakehouse_optimizer")));
        assertFalse(underTest.isLakehouseOptimizer(createBlueprintFile("cloudera_tohaz_optimalizalo")));
        assertFalse(underTest.isLakehouseOptimizer(createBlueprintFile("enterprise-datalake")));
    }

    @Test
    void testIsSpark4DetectsNameCaseInsensitive() {
        assertTrue(underTest.isSpark4(SPARK4_NAME));
        assertTrue(underTest.isSpark4("my spark4 template"));
        assertFalse(underTest.isSpark4(STANDARD_NAME));
    }

    @Test
    void testIsSpark4BlueprintFileUsesName() {
        assertFalse(underTest.isSpark4((BlueprintFile) null));
        assertTrue(underTest.isSpark4(createBlueprintFileWithName(SPARK4_NAME)));
        assertFalse(underTest.isSpark4(createBlueprintFileWithName(STANDARD_NAME)));
    }

    @Test
    void testIsHiddenByEntitlementHidesSpark4NameWhenNotEnabledForDefault() {
        assertTrue(underTest.isHiddenByEntitlement(SPARK4_NAME, DEFAULT, true, false));
        assertFalse(underTest.isHiddenByEntitlement(SPARK4_NAME, DEFAULT, true, true));
    }

    @Test
    void testIsHiddenByEntitlementKeepsNonSpark4NameWhenNotEnabled() {
        assertFalse(underTest.isHiddenByEntitlement(STANDARD_NAME, DEFAULT, true, false));
    }

    @Test
    void testIsHiddenByEntitlementHidesLakehouseOptimizerByNameWhenNotEnabledForDefault() {
        assertTrue(underTest.isHiddenByEntitlement(LAKEHOUSE_OPTIMIZER_NAME, DEFAULT, false, true));
        assertFalse(underTest.isHiddenByEntitlement(LAKEHOUSE_OPTIMIZER_NAME, DEFAULT, true, true));
    }

    @Test
    void testIsHiddenByEntitlementNeverHidesNonDefaultSpark4Name() {
        assertFalse(underTest.isHiddenByEntitlement(SPARK4_NAME, USER_MANAGED, true, false));
        assertFalse(underTest.isHiddenByEntitlement(SPARK4_NAME, SERVICE_MANAGED, true, false));
        assertFalse(underTest.isHiddenByEntitlement(SPARK4_NAME, null, true, false));
    }

    @Test
    void testIsHiddenByEntitlementNeverHidesNonDefaultLakehouseOptimizerName() {
        assertFalse(underTest.isHiddenByEntitlement(LAKEHOUSE_OPTIMIZER_NAME, USER_MANAGED, false, true));
    }

    @Test
    void testIsHiddenByEntitlementWithAccountIdResolvesEntitlementsForDefault() {
        lenient().when(entitlementService.isLakehouseOptimizerEnabled(ACCOUNT_ID)).thenReturn(true);
        lenient().when(entitlementService.isCdpSpark4Enabled(ACCOUNT_ID)).thenReturn(false);

        assertTrue(underTest.isHiddenByEntitlement(SPARK4_NAME, DEFAULT, ACCOUNT_ID));
        assertFalse(underTest.isHiddenByEntitlement(STANDARD_NAME, DEFAULT, ACCOUNT_ID));
    }

    @Test
    void testIsHiddenByEntitlementWithAccountIdDoesNotQueryEntitlementsForNonDefault() {
        assertFalse(underTest.isHiddenByEntitlement(SPARK4_NAME, USER_MANAGED, ACCOUNT_ID));
        assertFalse(underTest.isHiddenByEntitlement(LAKEHOUSE_OPTIMIZER_NAME, USER_MANAGED, ACCOUNT_ID));

        verifyNoInteractions(entitlementService);
    }

    @Test
    void testIsHiddenByEntitlementBlueprintFileUsesNameForSpark4() {
        lenient().when(entitlementService.isLakehouseOptimizerEnabled(ACCOUNT_ID)).thenReturn(true);
        lenient().when(entitlementService.isCdpSpark4Enabled(ACCOUNT_ID)).thenReturn(false);

        assertTrue(underTest.isHiddenByEntitlement(createBlueprintFileWithName(SPARK4_NAME), ACCOUNT_ID));
        assertFalse(underTest.isHiddenByEntitlement(createBlueprintFileWithName(STANDARD_NAME), ACCOUNT_ID));
    }

    @Test
    void testCreateFilterHidesSpark4NamedDefaultBlueprintWhenNotEnabled() {
        lenient().when(entitlementService.isLakehouseOptimizerEnabled(ACCOUNT_ID)).thenReturn(true);
        lenient().when(entitlementService.isCdpSpark4Enabled(ACCOUNT_ID)).thenReturn(false);

        BlueprintView spark4 = createBlueprintView(DEFAULT, "7.1.0", FALSE);
        spark4.setName(SPARK4_NAME);
        BlueprintView standard = createBlueprintView(DEFAULT, "7.1.0", FALSE);
        standard.setName(STANDARD_NAME);

        assertFalse(underTest.createFilter(true, ACCOUNT_ID).test(spark4));
        assertTrue(underTest.createFilter(true, ACCOUNT_ID).test(standard));
    }

    @Test
    void testCreateFilterShowsSpark4NamedDefaultBlueprintWhenEnabled() {
        lenient().when(entitlementService.isLakehouseOptimizerEnabled(ACCOUNT_ID)).thenReturn(true);
        lenient().when(entitlementService.isCdpSpark4Enabled(ACCOUNT_ID)).thenReturn(true);

        BlueprintView spark4 = createBlueprintView(DEFAULT, "7.1.0", FALSE);
        spark4.setName(SPARK4_NAME);

        assertTrue(underTest.createFilter(true, ACCOUNT_ID).test(spark4));
    }

    @Test
    void testCreateFilterShowsSpark4NamedUserManagedBlueprintWhenNotEnabled() {
        lenient().when(entitlementService.isLakehouseOptimizerEnabled(ACCOUNT_ID)).thenReturn(true);
        lenient().when(entitlementService.isCdpSpark4Enabled(ACCOUNT_ID)).thenReturn(false);

        BlueprintView spark4 = createBlueprintView(USER_MANAGED, "7.1.0", FALSE);
        spark4.setName(SPARK4_NAME);

        assertTrue(underTest.createFilter(true, ACCOUNT_ID).test(spark4));
    }

    private BlueprintView createBlueprintView(ResourceStatus status, String version, Boolean sdxReady) {
        BlueprintView blueprint = new BlueprintView();
        blueprint.setStatus(status);
        blueprint.setStackVersion(version);
        if (sdxReady != null) {
            blueprint.setTags(Json.silent(Map.of("shared_services_ready", sdxReady)));
        }
        return blueprint;
    }

    private BlueprintFile createBlueprintFile(String stackName) {
        return new BlueprintFile.Builder()
                .name("name")
                .blueprintText("blueprintText")
                .stackName(stackName)
                .stackVersion("stackVersion")
                .stackType("stackType")
                .resourceCrn("resourceCrn")
                .build();
    }

    private BlueprintFile createBlueprintFileWithName(String name) {
        return new BlueprintFile.Builder()
                .name(name)
                .blueprintText("blueprintText")
                .stackName("stackName")
                .stackVersion("stackVersion")
                .stackType("stackType")
                .resourceCrn("resourceCrn")
                .build();
    }
}
