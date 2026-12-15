package com.sequenceiq.cloudbreak.core.cluster;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.cloudbreak.TestUtil;
import com.sequenceiq.cloudbreak.api.endpoint.v4.common.StackType;
import com.sequenceiq.cloudbreak.api.endpoint.v4.common.Status;
import com.sequenceiq.cloudbreak.cloud.model.ClouderaManagerProduct;
import com.sequenceiq.cloudbreak.cloud.model.ClouderaManagerRepo;
import com.sequenceiq.cloudbreak.cluster.api.ClusterApi;
import com.sequenceiq.cloudbreak.cluster.api.ClusterSetupService;
import com.sequenceiq.cloudbreak.cluster.service.ClusterComponentConfigProvider;
import com.sequenceiq.cloudbreak.common.exception.CloudbreakServiceException;
import com.sequenceiq.cloudbreak.core.cluster.prerequisite.ClouderaManagerUpgradePrerequisiteService;
import com.sequenceiq.cloudbreak.core.flow2.cluster.datalake.upgrade.ClusterUpgradeService;
import com.sequenceiq.cloudbreak.domain.stack.Stack;
import com.sequenceiq.cloudbreak.domain.stack.cluster.Cluster;
import com.sequenceiq.cloudbreak.dto.StackDto;
import com.sequenceiq.cloudbreak.orchestrator.exception.CloudbreakOrchestratorException;
import com.sequenceiq.cloudbreak.reactor.api.event.cluster.upgrade.ClusterManagerUpgradeRequest;
import com.sequenceiq.cloudbreak.service.CloudbreakException;
import com.sequenceiq.cloudbreak.service.cluster.ClusterApiConnectors;
import com.sequenceiq.cloudbreak.service.stack.StackDtoService;
import com.sequenceiq.cloudbreak.service.upgrade.sync.component.CmServerQueryService;
import com.sequenceiq.common.model.OsType;

@ExtendWith(MockitoExtension.class)
public class ClusterManagerUpgradeManagementServiceTest {

    private static final Long STACK_ID = 1L;

    private static final String OLD_CM_VERSION = "7.2.2-12345";

    private static final String CM_VERSION = "7.2.6-12345";

    private static final String CM_VERSION_WITH_P = "7.2.6-12345p";

    private static final Set<ClouderaManagerProduct> UPGRADE_CANDIDATE_PRODUCTS = Set.of();

    @Mock
    private StackDtoService stackDtoService;

    @Mock
    private ClusterComponentConfigProvider clusterComponentConfigProvider;

    @Mock
    private ClusterApiConnectors clusterApiConnectors;

    @Mock
    private ClusterApi clusterApi;

    @Mock
    private CmServerQueryService cmServerQueryService;

    @Mock
    private ClusterUpgradeService clusterUpgradeService;

    @Mock
    private ClusterManagerUpgradeService clusterManagerUpgradeService;

    @Mock
    private ClusterSetupService clusterSetupService;

    @Mock
    private ClouderaManagerRepo clouderaManagerRepo;

    @Mock
    private ClouderaManagerCsdDownloaderService clouderaManagerCsdDownloaderService;

    @Mock
    private ClouderaManagerUpgradePrerequisiteService clouderaManagerUpgradePrerequisiteService;

    @InjectMocks
    private ClusterManagerUpgradeManagementService underTest;

    @Mock
    private StackDto stackDto;

    private Stack stack;

    private Cluster cluster;

    private static Stream<Arguments> cmVersions() {
        return Stream.of(
                Arguments.of(OLD_CM_VERSION, CM_VERSION, true, false, true, true, "7.3.1", false),
                Arguments.of(OLD_CM_VERSION, CM_VERSION, true, false, false, false, "7.3.1", false),
                Arguments.of(OLD_CM_VERSION, CM_VERSION, true, true, true, false, "7.3.1", false),
                Arguments.of(OLD_CM_VERSION, CM_VERSION, true, true, false, false, "7.3.1", false),
                Arguments.of(OLD_CM_VERSION, CM_VERSION, true, false, true, true, "7.3.1", false),
                Arguments.of(OLD_CM_VERSION, CM_VERSION, true, false, true, true, "7.3.1", true),
                Arguments.of(OLD_CM_VERSION, CM_VERSION, true, false, true, false, "7.3.2", true),
                Arguments.of(OLD_CM_VERSION, CM_VERSION, true, false, true, true, "7.3.2", false),
                Arguments.of(CM_VERSION,     CM_VERSION, false, false, true, true, "7.3.1", false),
                Arguments.of(CM_VERSION,     CM_VERSION, false, false, false, false, "7.3.1", false),
                Arguments.of(CM_VERSION,     CM_VERSION, false, true, false, false, "7.3.1", false),
                Arguments.of(CM_VERSION,     CM_VERSION, false, true, true, false, "7.3.1", false)
        );
    }

    @BeforeEach
    public void setUp() {
        stack = TestUtil.stack(Status.AVAILABLE, TestUtil.awsCredential());
        cluster = TestUtil.cluster();
        when(stackDtoService.getById(STACK_ID)).thenReturn(stackDto);
        lenient().when(stackDto.getId()).thenReturn(STACK_ID);
        lenient().when(clusterApiConnectors.getConnector(stackDto)).thenReturn(clusterApi);
        lenient().when(clusterApi.clusterSetupService()).thenReturn(clusterSetupService);
    }

    private void mockClusterAndStack() {
        when(stackDto.getCluster()).thenReturn(cluster);
        when(stackDto.getStack()).thenReturn(stack);
    }

    @ParameterizedTest
    @MethodSource("cmVersions")
    public void testUpgradeClusterManager(String oldCmVersion, String newCmVersion, boolean cmUpgradeNecessary, boolean rollingUpgradeEnabled,
            boolean runtimeUpgradeNecessary, boolean stopServices, String targetRuntimeVersion, boolean datalake)
            throws CloudbreakOrchestratorException, CloudbreakException {
        mockClusterAndStack();
        when(clouderaManagerRepo.getFullVersion()).thenReturn(newCmVersion);
        when(clusterComponentConfigProvider.getClouderaManagerRepoDetails(cluster.getId())).thenReturn(clouderaManagerRepo);
        when(cmServerQueryService.queryCmVersion(stackDto)).thenReturn(Optional.of(oldCmVersion)).thenReturn(Optional.of(newCmVersion));
        stack.setType(datalake ? StackType.DATALAKE : StackType.WORKLOAD);
        when(clusterUpgradeService.isRuntimeUpgradeNecessary(UPGRADE_CANDIDATE_PRODUCTS)).thenReturn(runtimeUpgradeNecessary);

        underTest.upgradeClusterManager(
                new ClusterManagerUpgradeRequest(STACK_ID, UPGRADE_CANDIDATE_PRODUCTS, rollingUpgradeEnabled, targetRuntimeVersion, OsType.RHEL8));

        if (stopServices) {
            verify(clusterApi).stopCluster(true);
        } else {
            verify(clusterApi, times(0)).stopCluster(true);
        }
        if (cmUpgradeNecessary) {
            verify(clusterApi).startClusterManagerAndAgents();
            verify(cmServerQueryService, times(2)).queryCmVersion(stackDto);
            verify(clusterUpgradeService).upgradeClusterManager(STACK_ID);
            verify(clusterManagerUpgradeService).upgradeClouderaManager(stackDto, clouderaManagerRepo, OsType.RHEL8, UPGRADE_CANDIDATE_PRODUCTS);
        }
        verify(clouderaManagerCsdDownloaderService).downloadCsdFiles(stackDto, cmUpgradeNecessary, UPGRADE_CANDIDATE_PRODUCTS, false);
    }

    @Test
    public void testUpgradeClusterManagerWhenCmVersionCollectionFails() throws CloudbreakOrchestratorException, CloudbreakException {
        mockClusterAndStack();
        when(clouderaManagerRepo.getFullVersion()).thenReturn(CM_VERSION);
        when(clusterComponentConfigProvider.getClouderaManagerRepoDetails(cluster.getId())).thenReturn(clouderaManagerRepo);
        when(cmServerQueryService.queryCmVersion(stackDto))
                .thenThrow(new CloudbreakServiceException("version mismatch error"))
                .thenReturn(Optional.of(CM_VERSION));
        when(clusterUpgradeService.isRuntimeUpgradeNecessary(UPGRADE_CANDIDATE_PRODUCTS)).thenReturn(true);

        underTest.upgradeClusterManager(new ClusterManagerUpgradeRequest(STACK_ID, UPGRADE_CANDIDATE_PRODUCTS, false, null, OsType.RHEL8));

        verify(clusterApiConnectors, times(3)).getConnector(stackDto);
        verify(clusterApi).stopCluster(true);
        verify(clusterApi).startClusterManagerAndAgents();
        verify(cmServerQueryService, times(2)).queryCmVersion(stackDto);
        verify(clusterUpgradeService).upgradeClusterManager(STACK_ID);
        verify(clusterManagerUpgradeService).upgradeClouderaManager(stackDto, clouderaManagerRepo, OsType.RHEL8, UPGRADE_CANDIDATE_PRODUCTS);
    }

    @Test
    public void testUpgradeClusterManagerVersionIsDifferentAfterTheUpgrade() throws CloudbreakOrchestratorException {
        mockClusterAndStack();
        when(clouderaManagerRepo.getFullVersion()).thenReturn(CM_VERSION);
        when(clusterComponentConfigProvider.getClouderaManagerRepoDetails(cluster.getId())).thenReturn(clouderaManagerRepo);
        when(cmServerQueryService.queryCmVersion(stackDto)).thenReturn(Optional.of(OLD_CM_VERSION)).thenReturn(Optional.of("wrong"));
        when(clusterUpgradeService.isRuntimeUpgradeNecessary(UPGRADE_CANDIDATE_PRODUCTS)).thenReturn(true);

        assertThrows(CloudbreakServiceException.class,
                () -> underTest.upgradeClusterManager(new ClusterManagerUpgradeRequest(STACK_ID, UPGRADE_CANDIDATE_PRODUCTS, true, null, OsType.RHEL8)));

        verify(cmServerQueryService, times(2)).queryCmVersion(stackDto);
        verify(clusterUpgradeService).upgradeClusterManager(STACK_ID);
        verify(clusterManagerUpgradeService).upgradeClouderaManager(stackDto, clouderaManagerRepo, OsType.RHEL8, UPGRADE_CANDIDATE_PRODUCTS);
        verifyNoInteractions(clusterApiConnectors);
    }

    @Test
    public void testUpgradeClusterManagerShouldSkipUpgradeWhenTheRequiredCmVersionIsAlreadyInstalled()
            throws CloudbreakOrchestratorException, CloudbreakException {
        mockClusterAndStack();
        when(clouderaManagerRepo.getFullVersion()).thenReturn(CM_VERSION_WITH_P);
        when(clusterComponentConfigProvider.getClouderaManagerRepoDetails(cluster.getId())).thenReturn(clouderaManagerRepo);
        when(cmServerQueryService.queryCmVersion(stackDto)).thenReturn(Optional.of(CM_VERSION_WITH_P));
        when(clusterUpgradeService.isRuntimeUpgradeNecessary(UPGRADE_CANDIDATE_PRODUCTS)).thenReturn(true);

        underTest.upgradeClusterManager(new ClusterManagerUpgradeRequest(STACK_ID, UPGRADE_CANDIDATE_PRODUCTS, true, null, OsType.RHEL8));

        verify(clusterComponentConfigProvider).getClouderaManagerRepoDetails(cluster.getId());
        verify(cmServerQueryService).queryCmVersion(stackDto);
        verify(clouderaManagerCsdDownloaderService).downloadCsdFiles(stackDto, false, UPGRADE_CANDIDATE_PRODUCTS, false);
        verifyNoInteractions(clusterManagerUpgradeService);
    }

    @Test
    public void testUpgradeClusterManagerShouldExecuteThePrerequisitesBeforeTheClusterManagerUpgrade()
            throws CloudbreakOrchestratorException, CloudbreakException {
        mockClusterAndStack();
        when(clouderaManagerRepo.getFullVersion()).thenReturn(CM_VERSION);
        when(clusterComponentConfigProvider.getClouderaManagerRepoDetails(cluster.getId())).thenReturn(clouderaManagerRepo);
        when(cmServerQueryService.queryCmVersion(stackDto)).thenReturn(Optional.of(OLD_CM_VERSION)).thenReturn(Optional.of(CM_VERSION));
        when(clusterUpgradeService.isRuntimeUpgradeNecessary(UPGRADE_CANDIDATE_PRODUCTS)).thenReturn(true);

        underTest.upgradeClusterManager(new ClusterManagerUpgradeRequest(STACK_ID, UPGRADE_CANDIDATE_PRODUCTS, true, null, OsType.RHEL8));

        InOrder inOrder = inOrder(clouderaManagerUpgradePrerequisiteService, clouderaManagerCsdDownloaderService, clusterUpgradeService);
        inOrder.verify(clouderaManagerUpgradePrerequisiteService).executePrerequisites(stackDto);
        inOrder.verify(clouderaManagerCsdDownloaderService).downloadCsdFiles(stackDto, true, UPGRADE_CANDIDATE_PRODUCTS, false);
        inOrder.verify(clusterUpgradeService).upgradeClusterManager(STACK_ID);
    }

    @Test
    public void testUpgradeClusterManagerShouldFailBeforeTheCsdDownloadWhenAPrerequisiteFails() {
        doThrow(new CloudbreakServiceException("prerequisite failed")).when(clouderaManagerUpgradePrerequisiteService).executePrerequisites(stackDto);

        assertThrows(CloudbreakServiceException.class,
                () -> underTest.upgradeClusterManager(new ClusterManagerUpgradeRequest(STACK_ID, UPGRADE_CANDIDATE_PRODUCTS, true, null, OsType.RHEL8)));

        verifyNoInteractions(clouderaManagerCsdDownloaderService, clusterUpgradeService, clusterManagerUpgradeService, clusterApiConnectors);
    }

    @Test
    public void testUpgradeClusterManagerShouldNotStopServicesOrUpgradeCmWhenTheCsdDownloadFails() {
        when(stackDto.getCluster()).thenReturn(cluster);
        when(clouderaManagerRepo.getFullVersion()).thenReturn(CM_VERSION);
        when(clusterComponentConfigProvider.getClouderaManagerRepoDetails(cluster.getId())).thenReturn(clouderaManagerRepo);
        when(cmServerQueryService.queryCmVersion(stackDto)).thenReturn(Optional.of(OLD_CM_VERSION));
        CloudbreakServiceException csdDownloadFailure = new CloudbreakServiceException("CSD download failed");
        doThrow(csdDownloadFailure).when(clouderaManagerCsdDownloaderService).downloadCsdFiles(stackDto, true, UPGRADE_CANDIDATE_PRODUCTS, false);

        CloudbreakServiceException exception = assertThrows(CloudbreakServiceException.class,
                () -> underTest.upgradeClusterManager(new ClusterManagerUpgradeRequest(STACK_ID, UPGRADE_CANDIDATE_PRODUCTS, false, null, OsType.RHEL8)));

        assertSame(csdDownloadFailure, exception);
        verifyNoInteractions(clusterUpgradeService, clusterManagerUpgradeService, clusterApiConnectors);
    }
}
