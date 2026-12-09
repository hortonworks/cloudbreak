package com.sequenceiq.cloudbreak.service.template;

import static com.sequenceiq.cloudbreak.api.endpoint.v4.common.ResourceStatus.DEFAULT;
import static com.sequenceiq.cloudbreak.api.endpoint.v4.common.ResourceStatus.USER_MANAGED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import com.sequenceiq.cloudbreak.api.endpoint.v4.common.ResourceStatus;
import com.sequenceiq.cloudbreak.auth.ThreadBasedUserCrnProvider;
import com.sequenceiq.cloudbreak.auth.altus.EntitlementService;
import com.sequenceiq.cloudbreak.common.exception.BadRequestException;
import com.sequenceiq.cloudbreak.common.exception.NotFoundException;
import com.sequenceiq.cloudbreak.domain.stack.cluster.ClusterTemplate;
import com.sequenceiq.cloudbreak.init.clustertemplate.DefaultClusterTemplateCache;
import com.sequenceiq.cloudbreak.repository.cluster.ClusterTemplateRepository;
import com.sequenceiq.cloudbreak.service.blueprint.BlueprintListFilters;
import com.sequenceiq.cloudbreak.service.stack.StackTemplateService;
import com.sequenceiq.cloudbreak.workspace.model.Tenant;
import com.sequenceiq.cloudbreak.workspace.model.Workspace;
import com.sequenceiq.distrox.v1.distrox.service.InternalClusterTemplateValidator;

@ExtendWith(MockitoExtension.class)
public class ClusterTemplateServiceTest {

    private static final String USER_CRN = "crn:cdp:iam:us-west-1:1234:user:5678";

    private static final String ACCOUNT_ID = "1234";

    private static final Long WORKSPACE_ID = 1L;

    private static final String SPARK4_NAME = "7.3.2 - Spark4 Data Engineering";

    private static final String SPARK4_CRN = "crn:spark4";

    private static final String LAKEHOUSE_OPTIMIZER_NAME = "Lakehouse Optimizer";

    private static final String LAKEHOUSE_OPTIMIZER_CRN = "crn:lakehouse";

    @Mock
    private ClusterTemplateRepository clusterTemplateRepository;

    @Mock
    private InternalClusterTemplateValidator internalClusterTemplateValidator;

    @Mock
    private DefaultClusterTemplateCache defaultClusterTemplateCache;

    @Mock
    private StackTemplateService stackTemplateService;

    @Spy
    private BlueprintListFilters blueprintListFilters;

    @Mock
    private EntitlementService entitlementService;

    @InjectMocks
    private ClusterTemplateService underTest;

    @org.junit.jupiter.api.BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(blueprintListFilters, "entitlementService", entitlementService);
    }

    @Test
    void testGetByCrnWhenSpark4DefaultClusterTemplateNotEntitledThenBadRequest() {
        ClusterTemplate clusterTemplate = createClusterTemplate(SPARK4_NAME, SPARK4_CRN, DEFAULT);
        when(clusterTemplateRepository.getByCrnForWorkspaceId(SPARK4_CRN, WORKSPACE_ID)).thenReturn(Optional.of(clusterTemplate));
        when(internalClusterTemplateValidator.shouldPopulate(clusterTemplate, false)).thenReturn(true);
        when(entitlementService.isCdpSpark4Enabled(ACCOUNT_ID)).thenReturn(false);

        assertThrows(BadRequestException.class, () -> ThreadBasedUserCrnProvider.doAs(USER_CRN,
                () -> underTest.getByCrn(SPARK4_CRN, WORKSPACE_ID, false)));
    }

    @Test
    void testGetByCrnWhenSpark4DefaultClusterTemplateEntitledThenReturned() {
        ClusterTemplate clusterTemplate = createClusterTemplate(SPARK4_NAME, SPARK4_CRN, DEFAULT);
        when(clusterTemplateRepository.getByCrnForWorkspaceId(SPARK4_CRN, WORKSPACE_ID)).thenReturn(Optional.of(clusterTemplate));
        when(internalClusterTemplateValidator.shouldPopulate(clusterTemplate, false)).thenReturn(true);
        when(entitlementService.isCdpSpark4Enabled(ACCOUNT_ID)).thenReturn(true);

        ClusterTemplate result = ThreadBasedUserCrnProvider.doAs(USER_CRN,
                () -> underTest.getByCrn(SPARK4_CRN, WORKSPACE_ID, false));

        assertEquals(clusterTemplate, result);
    }

    @Test
    void testGetByCrnWhenSpark4UserManagedClusterTemplateReachableAndEntitlementNotQueriedWhenNotEntitled() {
        ClusterTemplate clusterTemplate = createClusterTemplate(SPARK4_NAME, SPARK4_CRN, USER_MANAGED);
        when(clusterTemplateRepository.getByCrnForWorkspaceId(SPARK4_CRN, WORKSPACE_ID)).thenReturn(Optional.of(clusterTemplate));
        when(internalClusterTemplateValidator.shouldPopulate(clusterTemplate, false)).thenReturn(true);

        ClusterTemplate result = ThreadBasedUserCrnProvider.doAs(USER_CRN,
                () -> underTest.getByCrn(SPARK4_CRN, WORKSPACE_ID, false));

        assertEquals(clusterTemplate, result);
        verify(entitlementService, never()).isCdpSpark4Enabled(anyString());
        verify(entitlementService, never()).isLakehouseOptimizerEnabled(anyString());
    }

    @Test
    void testGetByCrnWhenLakehouseOptimizerUserManagedClusterTemplateReachableWhenNotEntitled() {
        ClusterTemplate clusterTemplate = createClusterTemplate(LAKEHOUSE_OPTIMIZER_NAME, LAKEHOUSE_OPTIMIZER_CRN, USER_MANAGED);
        when(clusterTemplateRepository.getByCrnForWorkspaceId(LAKEHOUSE_OPTIMIZER_CRN, WORKSPACE_ID)).thenReturn(Optional.of(clusterTemplate));
        when(internalClusterTemplateValidator.shouldPopulate(clusterTemplate, false)).thenReturn(true);

        ClusterTemplate result = ThreadBasedUserCrnProvider.doAs(USER_CRN,
                () -> underTest.getByCrn(LAKEHOUSE_OPTIMIZER_CRN, WORKSPACE_ID, false));

        assertEquals(clusterTemplate, result);
        verify(entitlementService, never()).isLakehouseOptimizerEnabled(anyString());
    }

    @Test
    void testDeleteByCrnWhenSpark4UserManagedClusterTemplateDeletableWhenNotEntitled() {
        ClusterTemplate clusterTemplate = createClusterTemplate(SPARK4_NAME, SPARK4_CRN, USER_MANAGED);
        when(clusterTemplateRepository.getByCrnForWorkspaceId(SPARK4_CRN, WORKSPACE_ID)).thenReturn(Optional.of(clusterTemplate));
        when(internalClusterTemplateValidator.shouldPopulate(clusterTemplate, false)).thenReturn(true);

        ClusterTemplate result = ThreadBasedUserCrnProvider.doAs(USER_CRN,
                () -> underTest.deleteByCrn(SPARK4_CRN, WORKSPACE_ID, false));

        assertEquals(clusterTemplate, result);
        verify(clusterTemplateRepository).delete(clusterTemplate);
        verify(stackTemplateService).delete(clusterTemplate.getStackTemplate());
        verify(entitlementService, never()).isCdpSpark4Enabled(anyString());
    }

    @Test
    void testGetByNameForWorkspaceIdWhenSpark4DefaultClusterTemplateNotEntitledThenNotFound() {
        ClusterTemplate clusterTemplate = createClusterTemplate(SPARK4_NAME, SPARK4_CRN, DEFAULT);
        when(entitlementService.isGlobalDefaultTemplateEnabled(ACCOUNT_ID)).thenReturn(true);
        when(defaultClusterTemplateCache.getTemplateByName(SPARK4_NAME)).thenReturn(Optional.of(clusterTemplate));
        when(entitlementService.isCdpSpark4Enabled(ACCOUNT_ID)).thenReturn(false);

        assertThrows(NotFoundException.class, () -> ThreadBasedUserCrnProvider.doAs(USER_CRN,
                () -> underTest.getByNameForWorkspaceId(SPARK4_NAME, WORKSPACE_ID)));
    }

    @Test
    void testGetByNameForWorkspaceIdWhenSpark4DefaultClusterTemplateEntitledThenReturned() {
        ClusterTemplate clusterTemplate = createClusterTemplate(SPARK4_NAME, SPARK4_CRN, DEFAULT);
        when(entitlementService.isGlobalDefaultTemplateEnabled(ACCOUNT_ID)).thenReturn(true);
        when(defaultClusterTemplateCache.getTemplateByName(SPARK4_NAME)).thenReturn(Optional.of(clusterTemplate));
        when(entitlementService.isCdpSpark4Enabled(ACCOUNT_ID)).thenReturn(true);

        ClusterTemplate result = ThreadBasedUserCrnProvider.doAs(USER_CRN,
                () -> underTest.getByNameForWorkspaceId(SPARK4_NAME, WORKSPACE_ID));

        assertEquals(clusterTemplate, result);
    }

    private ClusterTemplate createClusterTemplate(String name, String crn, ResourceStatus status) {
        ClusterTemplate clusterTemplate = new ClusterTemplate();
        clusterTemplate.setName(name);
        clusterTemplate.setResourceCrn(crn);
        clusterTemplate.setStatus(status);
        Tenant tenant = new Tenant();
        tenant.setName(ACCOUNT_ID);
        Workspace workspace = new Workspace();
        workspace.setTenant(tenant);
        clusterTemplate.setWorkspace(workspace);
        return clusterTemplate;
    }
}
