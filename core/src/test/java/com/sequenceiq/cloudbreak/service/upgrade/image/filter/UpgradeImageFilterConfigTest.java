package com.sequenceiq.cloudbreak.service.upgrade.image.filter;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Set;

import jakarta.inject.Inject;
import jakarta.inject.Named;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import com.sequenceiq.cloudbreak.auth.altus.EntitlementService;
import com.sequenceiq.cloudbreak.conf.UpgradeImageFilterConfig;
import com.sequenceiq.cloudbreak.service.image.CurrentImageUsageCondition;
import com.sequenceiq.cloudbreak.service.image.ImageCatalogService;
import com.sequenceiq.cloudbreak.service.image.ImageService;
import com.sequenceiq.cloudbreak.service.image.ImageUtil;
import com.sequenceiq.cloudbreak.service.stack.StackDtoService;
import com.sequenceiq.cloudbreak.service.upgrade.UpgradePermissionProvider;
import com.sequenceiq.cloudbreak.service.upgrade.image.ClusterUpgradeOsVersionFilterCondition;
import com.sequenceiq.cloudbreak.service.upgrade.image.OsChangeService;
import com.sequenceiq.cloudbreak.service.upgrade.image.OsChangeUpgradeCondition;
import com.sequenceiq.cloudbreak.service.upgrade.image.locked.LockedComponentChecker;
import com.sequenceiq.cloudbreak.service.upgrade.validation.EmbeddedDatabaseVersionService;
import com.sequenceiq.cloudbreak.service.upgrade.validation.PythonVersionBasedRuntimeVersionValidator;
import com.sequenceiq.cloudbreak.service.validation.SeLinuxValidationService;

@ExtendWith(MockitoExtension.class)
@SpringBootTest(classes = {UpgradeImageFilterConfigTest.TestAppContext.class, UpgradeImageFilterConfig.class})
class UpgradeImageFilterConfigTest {

    @Inject
    @Named("orderedUpgradeImageFilters")
    private List<UpgradeImageFilter> orderedUpgradeImageFilters;

    @Inject
    private Set<UpgradeImageFilter> upgradeImageFilters;

    @MockitoBean
    private LockedComponentChecker lockedComponentChecker;

    @MockitoBean
    private UpgradePermissionProvider upgradePermissionProvider;

    @MockitoBean
    private CurrentImageUsageCondition currentImageUsageCondition;

    @MockitoBean
    private EntitlementService entitlementService;

    @MockitoBean
    private ImageService imageService;

    @MockitoBean
    private PythonVersionBasedRuntimeVersionValidator pythonVersionBasedRuntimeVersionValidator;

    @MockitoBean
    private StackDtoService stackDtoService;

    @MockitoBean
    private ImageCatalogService imageCatalogService;

    @MockitoBean
    private OsChangeService osChangeService;

    @MockitoBean
    private ClusterUpgradeOsVersionFilterCondition clusterUpgradeOsVersionFilterCondition;

    @MockitoBean
    private ImageUtil imageUtil;

    @MockitoBean
    private OsChangeUpgradeCondition osChangeUpgradeCondition;

    @MockitoBean
    private SeLinuxValidationService seLinuxValidationService;

    @MockitoBean
    private EmbeddedDatabaseVersionService embeddedDatabaseVersionService;

    @Test
    void testImageUpgradeFiltersOrder() {
        assertEquals(upgradeImageFilters.size(), orderedUpgradeImageFilters.size());
        for (int i = 0; i < orderedUpgradeImageFilters.size(); i++) {
            assertEquals(i, orderedUpgradeImageFilters.get(i).getFilterOrderNumber().intValue());
        }
    }

    @Configuration
    @ComponentScan(basePackageClasses = {UpgradeImageFilter.class})
    static class TestAppContext {

    }
}