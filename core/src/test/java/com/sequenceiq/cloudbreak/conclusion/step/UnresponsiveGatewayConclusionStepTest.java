package com.sequenceiq.cloudbreak.conclusion.step;

import static com.sequenceiq.cloudbreak.conclusion.step.ConclusionMessage.GATEWAY_UNRESPONSIVE;
import static com.sequenceiq.cloudbreak.conclusion.step.ConclusionMessage.GATEWAY_UNRESPONSIVE_PROVIDER_IMPAIRED;
import static com.sequenceiq.cloudbreak.conclusion.step.ConclusionMessage.GATEWAY_UNRESPONSIVE_PROVIDER_OK;
import static com.sequenceiq.cloudbreak.conclusion.step.ConclusionMessage.GATEWAY_UNRESPONSIVE_PROVIDER_UNKNOWN;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.cloudbreak.cloud.model.CloudInstance;
import com.sequenceiq.cloudbreak.cloud.model.CloudVmInstanceProviderHealth;
import com.sequenceiq.cloudbreak.cloud.model.CloudVmInstanceProviderHealth.ProviderHealthStatus;
import com.sequenceiq.cloudbreak.cluster.api.ClusterApi;
import com.sequenceiq.cloudbreak.cluster.api.ClusterStatusService;
import com.sequenceiq.cloudbreak.cluster.status.ClusterManagerQuickCheckResult;
import com.sequenceiq.cloudbreak.converter.spi.InstanceMetaDataToCloudInstanceConverter;
import com.sequenceiq.cloudbreak.domain.stack.instance.InstanceMetaData;
import com.sequenceiq.cloudbreak.dto.StackDto;
import com.sequenceiq.cloudbreak.message.CloudbreakMessagesService;
import com.sequenceiq.cloudbreak.orchestrator.model.GatewayConfig;
import com.sequenceiq.cloudbreak.orchestrator.salt.SaltOrchestrator;
import com.sequenceiq.cloudbreak.service.GatewayConfigService;
import com.sequenceiq.cloudbreak.service.cluster.ClusterApiConnectors;
import com.sequenceiq.cloudbreak.service.stack.StackDtoService;
import com.sequenceiq.cloudbreak.service.stack.StackInstanceStatusChecker;
import com.sequenceiq.cloudbreak.view.StackView;

@ExtendWith(MockitoExtension.class)
class UnresponsiveGatewayConclusionStepTest {

    private static final long STACK_ID = 1L;

    private static final String FQDN = "master0.example.com";

    private static final String INSTANCE_ID = "i-123";

    private static final String DETAILS = "provider details";

    @Mock
    private StackDtoService stackDtoService;

    @Mock
    private GatewayConfigService gatewayConfigService;

    @Mock
    private SaltOrchestrator saltOrchestrator;

    @Mock
    private InstanceMetaDataToCloudInstanceConverter cloudInstanceConverter;

    @Mock
    private StackInstanceStatusChecker stackInstanceStatusChecker;

    @Mock
    private CloudbreakMessagesService cloudbreakMessagesService;

    @Mock
    private ClusterApiConnectors clusterApiConnectors;

    @InjectMocks
    private UnresponsiveGatewayConclusionStep underTest;

    private final GatewayConfig gatewayConfig = mock(GatewayConfig.class);

    private final ClusterApi connector = mock(ClusterApi.class);

    private final ClusterStatusService clusterStatusService = mock(ClusterStatusService.class);

    private final CloudInstance cloudInstance = mock(CloudInstance.class);

    private StackDto stackDto;

    private StackView stackView;

    private InstanceMetaData gateway;

    @BeforeEach
    void setUp() {
        stackDto = mock(StackDto.class);
        stackView = mock(StackView.class);
        gateway = new InstanceMetaData();
        gateway.setDiscoveryFQDN(FQDN);
        gateway.setInstanceId(INSTANCE_ID);
        lenient().when(stackDto.getStack()).thenReturn(stackView);
        when(stackDtoService.getById(STACK_ID)).thenReturn(stackDto);
    }

    private void setUpBootstrapUnavailable() {
        when(gatewayConfigService.getPrimaryGatewayConfig(stackDto)).thenReturn(gatewayConfig);
        when(saltOrchestrator.isBootstrapApiAvailable(gatewayConfig)).thenReturn(false);
        setUpCm(ClusterManagerQuickCheckResult.failure(0));
    }

    private void setUpCm(ClusterManagerQuickCheckResult result) {
        when(clusterApiConnectors.getConnector(stackDto)).thenReturn(connector);
        when(connector.clusterStatusService()).thenReturn(clusterStatusService);
        when(clusterStatusService.clusterManagerQuickCheck()).thenReturn(result);
    }

    private void setUpProviderHealth(List<CloudVmInstanceProviderHealth> health) {
        when(stackDto.getPrimaryGatewayInstance()).thenReturn(gateway);
        when(cloudInstanceConverter.convert(List.of(gateway), stackView)).thenReturn(List.of(cloudInstance));
        when(stackInstanceStatusChecker.queryInstanceProviderHealth(stackDto, List.of(cloudInstance))).thenReturn(health);
    }

    @Test
    void testSucceededWhenBootstrapApiAvailable() {
        when(gatewayConfigService.getPrimaryGatewayConfig(stackDto)).thenReturn(gatewayConfig);
        when(saltOrchestrator.isBootstrapApiAvailable(gatewayConfig)).thenReturn(true);

        Conclusion result = underTest.check(STACK_ID);

        assertFalse(result.isFailureFound());
        verifyNoInteractions(stackInstanceStatusChecker);
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 401, 502, 504})
    void testSucceededWhenCmAnswersButBootstrapApiDoesNot(int httpStatus) {
        when(gatewayConfigService.getPrimaryGatewayConfig(stackDto)).thenReturn(gatewayConfig);
        when(saltOrchestrator.isBootstrapApiAvailable(gatewayConfig)).thenReturn(false);
        setUpCm(httpStatus < 0 ? ClusterManagerQuickCheckResult.success() : ClusterManagerQuickCheckResult.failure(httpStatus));

        Conclusion result = underTest.check(STACK_ID);

        assertFalse(result.isFailureFound());
        verifyNoInteractions(stackInstanceStatusChecker);
    }

    @Test
    void testFailedWithUnknownProviderHealthWithDetails() {
        setUpBootstrapUnavailable();
        setUpProviderHealth(List.of(new CloudVmInstanceProviderHealth(cloudInstance, ProviderHealthStatus.UNKNOWN, DETAILS)));
        when(cloudbreakMessagesService.getMessageWithArgs(GATEWAY_UNRESPONSIVE_PROVIDER_UNKNOWN, FQDN, INSTANCE_ID, DETAILS)).thenReturn("unknown");

        Conclusion result = underTest.check(STACK_ID);

        assertEquals("unknown", result.getConclusion());
    }

    @Test
    void testHostNameFallsBackToIpWhenFqdnIsNull() {
        gateway.setDiscoveryFQDN(null);
        gateway.setPrivateIp("10.0.0.2");
        setUpBootstrapUnavailable();
        setUpProviderHealth(List.of());
        when(cloudbreakMessagesService.getMessageWithArgs(GATEWAY_UNRESPONSIVE, "10.0.0.2", INSTANCE_ID)).thenReturn("unresponsive");

        Conclusion result = underTest.check(STACK_ID);

        assertEquals("unresponsive", result.getConclusion());
    }

    @Test
    void testFailedWithImpairedProviderHealth() {
        setUpBootstrapUnavailable();
        setUpProviderHealth(List.of(new CloudVmInstanceProviderHealth(cloudInstance, ProviderHealthStatus.IMPAIRED, DETAILS)));
        when(cloudbreakMessagesService.getMessageWithArgs(GATEWAY_UNRESPONSIVE_PROVIDER_IMPAIRED, FQDN, INSTANCE_ID, DETAILS)).thenReturn("impaired");

        Conclusion result = underTest.check(STACK_ID);

        assertTrue(result.isFailureFound());
        assertEquals("impaired", result.getConclusion());
        assertEquals("impaired", result.getDetails());
    }

    @Test
    void testFailedWithOkProviderHealth() {
        setUpBootstrapUnavailable();
        setUpProviderHealth(List.of(new CloudVmInstanceProviderHealth(cloudInstance, ProviderHealthStatus.OK, DETAILS)));
        when(cloudbreakMessagesService.getMessageWithArgs(GATEWAY_UNRESPONSIVE_PROVIDER_OK, FQDN, INSTANCE_ID, DETAILS)).thenReturn("ok");

        Conclusion result = underTest.check(STACK_ID);

        assertTrue(result.isFailureFound());
        assertEquals("ok", result.getConclusion());
    }

    @Test
    void testFailedWithoutProviderHealth() {
        setUpBootstrapUnavailable();
        setUpProviderHealth(List.of());
        when(cloudbreakMessagesService.getMessageWithArgs(GATEWAY_UNRESPONSIVE, FQDN, INSTANCE_ID)).thenReturn("unresponsive");

        Conclusion result = underTest.check(STACK_ID);

        assertTrue(result.isFailureFound());
        assertEquals("unresponsive", result.getConclusion());
    }

    @Test
    void testFailedWithUnknownProviderHealth() {
        setUpBootstrapUnavailable();
        setUpProviderHealth(List.of(new CloudVmInstanceProviderHealth(cloudInstance, ProviderHealthStatus.UNKNOWN, " ")));
        when(cloudbreakMessagesService.getMessageWithArgs(GATEWAY_UNRESPONSIVE, FQDN, INSTANCE_ID)).thenReturn("unresponsive");

        Conclusion result = underTest.check(STACK_ID);

        assertTrue(result.isFailureFound());
        assertEquals("unresponsive", result.getConclusion());
    }

    @Test
    void testBootstrapCheckThrowingIsTreatedAsUnavailable() {
        when(gatewayConfigService.getPrimaryGatewayConfig(stackDto)).thenReturn(gatewayConfig);
        when(saltOrchestrator.isBootstrapApiAvailable(gatewayConfig)).thenThrow(new RuntimeException("error"));
        setUpCm(ClusterManagerQuickCheckResult.failure(0));
        setUpProviderHealth(List.of());
        when(cloudbreakMessagesService.getMessageWithArgs(GATEWAY_UNRESPONSIVE, FQDN, INSTANCE_ID)).thenReturn("unresponsive");

        Conclusion result = underTest.check(STACK_ID);

        assertTrue(result.isFailureFound());
    }

    @Test
    void testSucceededWhenNoPrimaryGateway() {
        setUpBootstrapUnavailable();
        when(stackDto.getPrimaryGatewayInstance()).thenReturn(null);

        Conclusion result = underTest.check(STACK_ID);

        assertFalse(result.isFailureFound());
        verifyNoInteractions(stackInstanceStatusChecker);
    }

    @Test
    void testSucceededWhenUnexpectedExceptionHappens() {
        setUpBootstrapUnavailable();
        when(stackDto.getPrimaryGatewayInstance()).thenReturn(gateway);
        when(cloudInstanceConverter.convert(List.of(gateway), stackView)).thenThrow(new RuntimeException("error"));

        Conclusion result = underTest.check(STACK_ID);

        assertFalse(result.isFailureFound());
    }
}
