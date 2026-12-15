package com.sequenceiq.cloudbreak.core.cluster;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.cloudbreak.cloud.model.ClouderaManagerProduct;
import com.sequenceiq.cloudbreak.common.exception.CloudbreakServiceException;
import com.sequenceiq.cloudbreak.common.exception.NotFoundException;
import com.sequenceiq.cloudbreak.core.bootstrap.service.host.ClusterHostServiceRunner;
import com.sequenceiq.cloudbreak.core.bootstrap.service.host.decorator.CsdParcelDecorator;
import com.sequenceiq.cloudbreak.dto.StackDto;
import com.sequenceiq.cloudbreak.orchestrator.exception.CloudbreakOrchestratorFailedException;
import com.sequenceiq.cloudbreak.orchestrator.host.HostOrchestrator;
import com.sequenceiq.cloudbreak.orchestrator.host.OrchestratorStateParams;
import com.sequenceiq.cloudbreak.orchestrator.model.SaltPillarProperties;
import com.sequenceiq.cloudbreak.service.salt.SaltStateParamsService;
import com.sequenceiq.cloudbreak.view.ClusterView;

@ExtendWith(MockitoExtension.class)
class ClouderaManagerCsdDownloaderServiceTest {

    private static final long STACK_ID = 1L;

    private static final int MAX_RETRY_ON_ERROR = 3;

    private static final int MAX_RETRY = 200;

    private static final String STATE = "cloudera/csd/init";

    private static final String CM_HOST = "cm.example.com";

    @InjectMocks
    private ClouderaManagerCsdDownloaderService underTest;

    @Mock
    private SaltStateParamsService saltStateParamsService;

    @Mock
    private HostOrchestrator hostOrchestrator;

    @Mock
    private ClusterHostServiceRunner clusterHostServiceRunner;

    @Mock
    private CsdParcelDecorator csdParcelDecorator;

    @Mock
    private ClusterManagerRestartService clusterManagerRestartService;

    @Test
    void testDownloadCsdFilesShouldDownloadTheCsdFilesWithoutCmRestart() throws CloudbreakOrchestratorFailedException {
        StackDto stackDto = mock(StackDto.class);
        ClusterView clusterView = mock(ClusterView.class);
        Set<ClouderaManagerProduct> upgradeCandidateProducts = new HashSet<>();
        OrchestratorStateParams orchestratorStateParams = mock(OrchestratorStateParams.class);
        Map<String, SaltPillarProperties> pillarProperties = mock(HashMap.class);

        when(stackDto.getId()).thenReturn(STACK_ID);
        when(stackDto.getCluster()).thenReturn(clusterView);
        when(clusterView.getId()).thenReturn(STACK_ID);
        when(csdParcelDecorator.addCsdParcelsToServicePillar(upgradeCandidateProducts, false)).thenReturn(pillarProperties);
        when(saltStateParamsService.createStateParams(stackDto, STATE, true, MAX_RETRY, MAX_RETRY_ON_ERROR)).thenReturn(orchestratorStateParams);

        underTest.downloadCsdFiles(stackDto, true, upgradeCandidateProducts, false);

        verify(clusterHostServiceRunner).redeployStates(stackDto);
        verify(hostOrchestrator).saveCustomPillars(any(), any(), any());
        verify(hostOrchestrator).runOrchestratorState(orchestratorStateParams);
        verifyNoInteractions(clusterManagerRestartService);
    }

    @Test
    void testDownloadCsdFilesShouldDownloadTheCsdFilesWithCmRestart() throws CloudbreakOrchestratorFailedException {
        StackDto stackDto = mock(StackDto.class);
        ClusterView clusterView = mock(ClusterView.class);
        Set<ClouderaManagerProduct> upgradeCandidateProducts = new HashSet<>();
        OrchestratorStateParams orchestratorStateParams = mock(OrchestratorStateParams.class);
        Map<String, SaltPillarProperties> pillarProperties = mock(HashMap.class);

        when(stackDto.getId()).thenReturn(STACK_ID);
        when(stackDto.getCluster()).thenReturn(clusterView);
        when(clusterView.getId()).thenReturn(STACK_ID);
        when(csdParcelDecorator.addCsdParcelsToServicePillar(upgradeCandidateProducts, false)).thenReturn(pillarProperties);
        when(saltStateParamsService.createStateParams(stackDto, STATE, true, MAX_RETRY, MAX_RETRY_ON_ERROR)).thenReturn(orchestratorStateParams);

        underTest.downloadCsdFiles(stackDto, false, upgradeCandidateProducts, false);

        verify(clusterHostServiceRunner).redeployStates(stackDto);
        verify(hostOrchestrator).saveCustomPillars(any(), any(), any());
        verify(hostOrchestrator).runOrchestratorState(orchestratorStateParams);
        verify(clusterManagerRestartService).restartClouderaManager(stackDto);
    }

    @Test
    void testDownloadCsdFilesShouldRunTheDownloadOnlyOnTheClouderaManagerServer() throws CloudbreakOrchestratorFailedException {
        StackDto stackDto = mock(StackDto.class);
        ClusterView clusterView = mock(ClusterView.class);
        Set<ClouderaManagerProduct> upgradeCandidateProducts = new HashSet<>();
        OrchestratorStateParams orchestratorStateParams = mock(OrchestratorStateParams.class);
        Map<String, SaltPillarProperties> pillarProperties = mock(HashMap.class);

        when(stackDto.getId()).thenReturn(STACK_ID);
        when(stackDto.getCluster()).thenReturn(clusterView);
        when(clusterView.getId()).thenReturn(STACK_ID);
        when(csdParcelDecorator.addCsdParcelsToServicePillar(upgradeCandidateProducts, true)).thenReturn(pillarProperties);
        when(saltStateParamsService.createStateParams(stackDto, STATE, true, MAX_RETRY, MAX_RETRY_ON_ERROR)).thenReturn(orchestratorStateParams);

        underTest.downloadCsdFiles(stackDto, true, upgradeCandidateProducts, true);

        verify(saltStateParamsService).createStateParams(stackDto, STATE, true, MAX_RETRY, MAX_RETRY_ON_ERROR);
        verifyNoMoreInteractions(saltStateParamsService);
        verify(hostOrchestrator).saveCustomPillars(any(), any(), eq(orchestratorStateParams));
        verify(hostOrchestrator).runOrchestratorState(orchestratorStateParams);
    }

    @Test
    void testDownloadCsdFilesShouldFailAndNotRestartCmWhenTheDownloadFails() throws CloudbreakOrchestratorFailedException {
        StackDto stackDto = mock(StackDto.class);
        ClusterView clusterView = mock(ClusterView.class);
        Set<ClouderaManagerProduct> upgradeCandidateProducts = new HashSet<>();
        OrchestratorStateParams orchestratorStateParams = mock(OrchestratorStateParams.class);
        Map<String, SaltPillarProperties> pillarProperties = mock(HashMap.class);

        when(stackDto.getId()).thenReturn(STACK_ID);
        when(stackDto.getCluster()).thenReturn(clusterView);
        when(clusterView.getId()).thenReturn(STACK_ID);
        when(csdParcelDecorator.addCsdParcelsToServicePillar(upgradeCandidateProducts, false)).thenReturn(pillarProperties);
        when(saltStateParamsService.createStateParams(stackDto, STATE, true, MAX_RETRY, MAX_RETRY_ON_ERROR)).thenReturn(orchestratorStateParams);
        when(stackDto.getPrimaryGatewayFQDN()).thenReturn(Optional.of(CM_HOST));
        doThrow(new CloudbreakOrchestratorFailedException("download-csd failed")).when(hostOrchestrator).runOrchestratorState(orchestratorStateParams);

        CloudbreakServiceException exception = assertThrows(CloudbreakServiceException.class,
                () -> underTest.downloadCsdFiles(stackDto, false, upgradeCandidateProducts, false));

        assertThat(exception)
                .hasMessageContaining("Failed to download the CSD files on the Cloudera Manager server (" + CM_HOST + ")")
                .hasMessageContaining("download-csd failed");
        verifyNoInteractions(clusterManagerRestartService);
    }

    @Test
    void testDownloadCsdFilesShouldKeepTheCauseWhenThePrimaryGatewayIsMissing() {
        StackDto stackDto = mock(StackDto.class);
        Set<ClouderaManagerProduct> upgradeCandidateProducts = new HashSet<>();
        Map<String, SaltPillarProperties> pillarProperties = mock(HashMap.class);
        NotFoundException gatewayNotFound = new NotFoundException("Gateway instance does not found");

        when(csdParcelDecorator.addCsdParcelsToServicePillar(upgradeCandidateProducts, false)).thenReturn(pillarProperties);
        when(saltStateParamsService.createStateParams(stackDto, STATE, true, MAX_RETRY, MAX_RETRY_ON_ERROR)).thenThrow(gatewayNotFound);
        when(stackDto.getPrimaryGatewayFQDN()).thenReturn(Optional.empty());

        CloudbreakServiceException exception = assertThrows(CloudbreakServiceException.class,
                () -> underTest.downloadCsdFiles(stackDto, false, upgradeCandidateProducts, false));

        assertThat(exception)
                .hasMessageContaining("Failed to download the CSD files on the Cloudera Manager server (unknown host)")
                .hasMessageContaining("Gateway instance does not found")
                .hasCause(gatewayNotFound);
        verifyNoInteractions(hostOrchestrator, clusterManagerRestartService);
    }

    @Test
    void testDownloadCsdFilesShouldNotDownloadTheCsdFilesWhenThereIsNoCandidateProduct() {
        StackDto stackDto = mock(StackDto.class);
        Set<ClouderaManagerProduct> upgradeCandidateProducts = new HashSet<>();

        when(csdParcelDecorator.addCsdParcelsToServicePillar(upgradeCandidateProducts, false)).thenReturn(Collections.emptyMap());

        underTest.downloadCsdFiles(stackDto, false, upgradeCandidateProducts, false);
    }

}