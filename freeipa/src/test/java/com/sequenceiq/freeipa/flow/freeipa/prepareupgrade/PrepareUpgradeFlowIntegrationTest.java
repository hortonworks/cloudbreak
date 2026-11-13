package com.sequenceiq.freeipa.flow.freeipa.prepareupgrade;

import static com.sequenceiq.freeipa.api.v1.freeipa.stack.model.common.DetailedStackStatus.AVAILABLE;
import static com.sequenceiq.freeipa.api.v1.freeipa.stack.model.common.DetailedStackStatus.CLUSTER_OPERATION;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import jakarta.inject.Inject;

import org.apache.commons.lang3.tuple.Pair;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Profile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import com.sequenceiq.cloudbreak.auth.ThreadBasedUserCrnProvider;
import com.sequenceiq.cloudbreak.cloud.Authenticator;
import com.sequenceiq.cloudbreak.cloud.CloudConnector;
import com.sequenceiq.cloudbreak.cloud.ResourceConnector;
import com.sequenceiq.cloudbreak.cloud.Setup;
import com.sequenceiq.cloudbreak.cloud.context.AuthenticatedContext;
import com.sequenceiq.cloudbreak.cloud.exception.CloudImageFallbackException;
import com.sequenceiq.cloudbreak.cloud.handler.CheckImageHandler;
import com.sequenceiq.cloudbreak.cloud.handler.PrepareImageHandler;
import com.sequenceiq.cloudbreak.cloud.init.CloudPlatformConnectors;
import com.sequenceiq.cloudbreak.cloud.init.CloudPlatformInitializer;
import com.sequenceiq.cloudbreak.cloud.model.CloudStack;
import com.sequenceiq.cloudbreak.cloud.model.Image;
import com.sequenceiq.cloudbreak.common.exception.CloudbreakServiceException;
import com.sequenceiq.cloudbreak.common.json.Json;
import com.sequenceiq.cloudbreak.ha.NodeConfig;
import com.sequenceiq.cloudbreak.ha.service.NodeValidator;
import com.sequenceiq.common.api.type.ImageStatus;
import com.sequenceiq.common.api.type.ImageStatusResult;
import com.sequenceiq.environment.environment.dto.FreeIpaLoadBalancerType;
import com.sequenceiq.flow.api.model.FlowIdentifier;
import com.sequenceiq.flow.core.FlowRegister;
import com.sequenceiq.flow.core.edh.FlowUsageSender;
import com.sequenceiq.flow.core.stats.FlowOperationStatisticsPersister;
import com.sequenceiq.flow.repository.FlowLogRepository;
import com.sequenceiq.flow.service.FlowCancelService;
import com.sequenceiq.freeipa.api.v1.freeipa.stack.model.common.image.ImageSettingsRequest;
import com.sequenceiq.freeipa.converter.cloud.CredentialToCloudCredentialConverter;
import com.sequenceiq.freeipa.converter.cloud.ResourceToCloudResourceConverter;
import com.sequenceiq.freeipa.converter.cloud.StackToCloudStackConverter;
import com.sequenceiq.freeipa.converter.image.ImageConverter;
import com.sequenceiq.freeipa.dto.ImageWrapper;
import com.sequenceiq.freeipa.entity.InstanceGroup;
import com.sequenceiq.freeipa.entity.InstanceMetaData;
import com.sequenceiq.freeipa.entity.LoadBalancer;
import com.sequenceiq.freeipa.entity.Resource;
import com.sequenceiq.freeipa.entity.Stack;
import com.sequenceiq.freeipa.events.EventSenderService;
import com.sequenceiq.freeipa.flow.AbstractFreeIpaFlowIntegrationTest;
import com.sequenceiq.freeipa.flow.FlowIntegrationTestConfig;
import com.sequenceiq.freeipa.flow.StackStatusFinalizer;
import com.sequenceiq.freeipa.flow.freeipa.common.FreeIpaFailedFlowAnalyzer;
import com.sequenceiq.freeipa.flow.freeipa.common.FreeIpaValidationProperties;
import com.sequenceiq.freeipa.flow.freeipa.prepareupgrade.event.PrepareUpgradeTriggerEvent;
import com.sequenceiq.freeipa.flow.freeipa.prepareupgrade.handler.PrepareUpgradeFailureCleanupHandler;
import com.sequenceiq.freeipa.flow.freeipa.prepareupgrade.handler.PrepareUpgradeLbDeletionHandler;
import com.sequenceiq.freeipa.flow.freeipa.prepareupgrade.handler.PrepareUpgradeLbProvisionHandler;
import com.sequenceiq.freeipa.flow.freeipa.prepareupgrade.handler.PrepareUpgradeMetadataCollectionHandler;
import com.sequenceiq.freeipa.flow.stack.provision.action.StackProvisionService;
import com.sequenceiq.freeipa.service.CredentialService;
import com.sequenceiq.freeipa.service.freeipa.flow.FreeIpaFlowManager;
import com.sequenceiq.freeipa.service.image.ImageFallbackService;
import com.sequenceiq.freeipa.service.image.ImageService;
import com.sequenceiq.freeipa.service.loadbalancer.FreeIpaLoadBalancerConfigurationService;
import com.sequenceiq.freeipa.service.loadbalancer.FreeIpaLoadBalancerCreationService;
import com.sequenceiq.freeipa.service.loadbalancer.FreeIpaLoadBalancerMetadataCollectionService;
import com.sequenceiq.freeipa.service.loadbalancer.FreeIpaLoadBalancerProvisionCondition;
import com.sequenceiq.freeipa.service.loadbalancer.FreeIpaLoadBalancerService;
import com.sequenceiq.freeipa.service.operation.OperationService;
import com.sequenceiq.freeipa.service.resource.ResourceAttributeUtil;
import com.sequenceiq.freeipa.service.resource.ResourceService;
import com.sequenceiq.freeipa.service.stack.StackService;
import com.sequenceiq.freeipa.service.stack.StackUpdater;

import io.micrometer.core.instrument.MeterRegistry;

@ActiveProfiles("integration-test")
@ExtendWith({SpringExtension.class, MockitoExtension.class})
// Boot 4 removed MockitoTestExecutionListener, which initialised bare @Mock fields and used lenient
// stubbing. MockitoExtension restores the initialisation; LENIENT keeps the previous strictness.
@MockitoSettings(strictness = Strictness.LENIENT)
class PrepareUpgradeFlowIntegrationTest extends AbstractFreeIpaFlowIntegrationTest {

    private static final String USER_CRN = "crn:cdp:iam:us-west-1:" + UUID.randomUUID() + ":user:" + UUID.randomUUID();

    private static final long STACK_ID = 1L;

    private static final String ENVIRONMENT_CRN = "crn:cdp:environments:us-west-1:accountId:environment:env-id";

    private static final String OPERATION_ID = UUID.randomUUID().toString();

    private static final String ACCOUNT_ID = "accountId";

    @Inject
    private FlowRegister flowRegister;

    @Inject
    private FlowLogRepository flowLogRepository;

    @Inject
    private FreeIpaFlowManager freeIpaFlowManager;

    @MockitoBean
    private StackService stackService;

    @MockitoBean
    private FlowOperationStatisticsPersister flowOperationStatisticsPersister;

    @MockitoBean
    private StackToCloudStackConverter stackToCloudStackConverter;

    @MockitoBean
    private CredentialToCloudCredentialConverter credentialToCloudCredentialConverter;

    @MockitoBean
    private CredentialService credentialService;

    @MockitoBean
    private ResourceService resourceService;

    @MockitoBean
    private CloudPlatformConnectors cloudPlatformConnectors;

    @MockitoBean
    private ResourceConnector resourceConnector;

    @MockitoBean
    private StackUpdater stackUpdater;

    @MockitoBean
    private NodeConfig nodeConfig;

    @MockitoBean
    private MeterRegistry meterRegistry;

    @MockitoBean
    private OperationService operationService;

    @MockitoBean
    private FreeIpaLoadBalancerConfigurationService freeIpaLoadBalancerConfigurationService;

    @MockitoBean
    private FreeIpaLoadBalancerService freeIpaLoadBalancerService;

    @MockitoBean
    private FreeIpaLoadBalancerProvisionCondition freeIpaLoadBalancerProvisionCondition;

    @MockitoBean
    private FreeIpaLoadBalancerCreationService freeIpaLoadBalancerCreationService;

    @MockitoBean
    private FreeIpaLoadBalancerMetadataCollectionService freeIpaLoadBalancerMetadataCollectionService;

    @MockitoBean
    private NodeValidator nodeValidator;

    @MockitoBean
    private FlowCancelService flowCancelService;

    @MockitoBean
    private FlowUsageSender flowUsageSender;

    @MockitoBean
    private StackStatusFinalizer stackStatusFinalizer;

    @MockitoBean
    private EventSenderService eventSenderService;

    @MockitoBean
    private ImageService imageService;

    @MockitoBean
    private ImageFallbackService imageFallbackService;

    @MockitoBean
    private ImageConverter imageConverter;

    @MockitoBean
    private StackProvisionService stackProvisionService;

    @MockitoBean
    private PrepareUpgradeSecurityGroupValidationRequestProvider prepareUpgradeSecurityGroupValidationRequestProvider;

    @MockitoBean
    private com.sequenceiq.freeipa.converter.cloud.CredentialToExtendedCloudCredentialConverter credentialToExtendedCloudCredentialConverter;

    @Mock
    private AuthenticatedContext ac;

    @Mock
    private CloudStack cloudStack;

    private Setup setup;

    private Stack stack;

    @BeforeEach
    public void setup() {
        stack = new Stack();
        stack.setId(STACK_ID);
        stack.setEnvironmentCrn(ENVIRONMENT_CRN);
        stack.setAccountId(ACCOUNT_ID);
        InstanceGroup ig = new InstanceGroup();
        InstanceMetaData instanceMetaData = new InstanceMetaData();
        ig.setInstanceMetaData(Set.of(instanceMetaData));
        stack.setInstanceGroups(Set.of(ig));
        when(stackService.getByIdWithListsInTransaction(STACK_ID)).thenReturn(stack);
        when(credentialService.getCredentialByEnvCrn(ENVIRONMENT_CRN))
                .thenReturn(new com.sequenceiq.freeipa.dto.Credential("AWS", "cred", "{}", "crn", ACCOUNT_ID));
        when(stackToCloudStackConverter.convert(stack)).thenReturn(cloudStack);
        when(cloudStack.toBuilder()).thenAnswer(invocation -> CloudStack.builder());

        CloudConnector cloudConnector = mock(CloudConnector.class);
        when(cloudPlatformConnectors.get(any(), any())).thenReturn(cloudConnector);
        when(cloudPlatformConnectors.get(any())).thenReturn(cloudConnector);
        Authenticator authenticator = mock(Authenticator.class);
        when(authenticator.authenticate(any(), any())).thenReturn(ac);
        when(cloudConnector.authentication()).thenReturn(authenticator);
        when(cloudConnector.resources()).thenReturn(resourceConnector);

        setup = mock(Setup.class);
        when(cloudConnector.setup()).thenReturn(setup);
        when(setup.prepareImage(any(), any(), any(), any(), any())).thenReturn(Optional.empty());
        when(setup.checkImageStatus(any(), any(), any())).thenReturn(new ImageStatusResult(ImageStatus.CREATE_FINISHED, 100));

        ImageWrapper imageWrapper = mock(ImageWrapper.class);
        when(imageService.fetchImageWrapperAndName(eq(stack), any())).thenReturn(Pair.of(imageWrapper, "targetImageName"));
        Image image = mock(Image.class);
        when(image.getImageName()).thenReturn("targetImageName");
        when(imageConverter.convert(any(Pair.class))).thenReturn(image);
        when(imageFallbackService.imageFallbackPermitted(any(String.class), eq(stack))).thenReturn(false);

        doNothing().when(nodeValidator).checkForRecentHeartbeat();
    }

    @Test
    public void testSuccessfulAwsFlowWithLbCreation() throws Exception {
        stack.setCloudPlatform("AWS");
        when(freeIpaLoadBalancerService.findByStackId(STACK_ID)).thenReturn(Optional.empty());
        when(freeIpaLoadBalancerProvisionCondition.loadBalancerProvisionEnabled(STACK_ID, FreeIpaLoadBalancerType.INTERNAL_NLB)).thenReturn(true);

        LoadBalancer loadBalancer = new LoadBalancer();
        when(freeIpaLoadBalancerConfigurationService.createLoadBalancerConfiguration(eq(STACK_ID), any())).thenReturn(loadBalancer);
        when(resourceService.findAllByStackId(STACK_ID)).thenReturn(List.of());

        testFlow();

        InOrder stackStatusVerify = inOrder(stackUpdater);
        stackStatusVerify.verify(stackUpdater).updateStackStatus(stack, CLUSTER_OPERATION,
                "Preparing image on cloud provider side");
        stackStatusVerify.verify(stackUpdater).updateStackStatus(stack, CLUSTER_OPERATION,
                "Preparing FreeIPA upgrade: creating temporary load balancer");
        stackStatusVerify.verify(stackUpdater).updateStackStatus(stack, CLUSTER_OPERATION,
                "Preparing FreeIPA upgrade: provisioning temporary load balancer");
        stackStatusVerify.verify(stackUpdater).updateStackStatus(stack, CLUSTER_OPERATION,
                "Preparing FreeIPA upgrade: collecting load balancer metadata");
        stackStatusVerify.verify(stackUpdater).updateStackStatus(stack, CLUSTER_OPERATION,
                "Preparing FreeIPA upgrade: removing temporary load balancer");
        stackStatusVerify.verify(stackUpdater).updateStackStatus(stack, AVAILABLE,
                "FreeIPA upgrade preparation completed");
        stackStatusVerify.verifyNoMoreInteractions();

        verify(freeIpaLoadBalancerConfigurationService).createLoadBalancerConfiguration(eq(STACK_ID), any());
        verify(freeIpaLoadBalancerService).save(loadBalancer);
        verify(freeIpaLoadBalancerCreationService).createLoadBalancer(any());
        verify(freeIpaLoadBalancerMetadataCollectionService).collectLoadBalancerMetadata(any());
        verify(freeIpaLoadBalancerService).delete(STACK_ID);
        verify(operationService).completeOperation(eq(ACCOUNT_ID), eq(OPERATION_ID), eq(List.of()), eq(List.of()));
    }

    @Test
    public void testNonAwsFlowSkipsLbCreation() {
        stack.setCloudPlatform("AZURE");

        testFlow();

        InOrder stackStatusVerify = inOrder(stackUpdater);
        stackStatusVerify.verify(stackUpdater).updateStackStatus(stack, CLUSTER_OPERATION,
                "Preparing image on cloud provider side");
        stackStatusVerify.verify(stackUpdater).updateStackStatus(stack, AVAILABLE,
                "FreeIPA upgrade preparation completed");
        stackStatusVerify.verifyNoMoreInteractions();

        verifyNoInteractions(freeIpaLoadBalancerConfigurationService);
        verify(freeIpaLoadBalancerService, never()).save(any());
        verifyNoInteractions(freeIpaLoadBalancerCreationService);
        verifyNoInteractions(freeIpaLoadBalancerMetadataCollectionService);
        verify(operationService).completeOperation(eq(ACCOUNT_ID), eq(OPERATION_ID), eq(List.of()), eq(List.of()));
    }

    @Test
    public void testChainedNonFinalFlowDoesNotCompleteOperation() {
        stack.setCloudPlatform("AZURE");

        testFlow(true, false);

        InOrder stackStatusVerify = inOrder(stackUpdater);
        stackStatusVerify.verify(stackUpdater).updateStackStatus(stack, CLUSTER_OPERATION,
                "Preparing image on cloud provider side");
        stackStatusVerify.verify(stackUpdater).updateStackStatus(stack, CLUSTER_OPERATION,
                "FreeIPA upgrade preparation completed");
        stackStatusVerify.verifyNoMoreInteractions();

        verify(stackUpdater, never()).updateStackStatus(eq(stack), eq(AVAILABLE), any(String.class));
        verify(operationService, never()).completeOperation(any(), any(), any(), any());
        verify(operationService, never()).failOperation(any(), any(), any(), any(), any());
    }

    @Test
    public void testAzureImageFallbackSetsFallbackImage() throws Exception {
        stack.setCloudPlatform("AZURE");
        when(imageFallbackService.imageFallbackPermitted(any(String.class), eq(stack))).thenReturn(true);
        when(imageService.determineImageNameByRegion(any(), any(), any())).thenReturn("fallbackImageName");
        when(setup.prepareImage(any(), any(), any(), any(), any())).thenThrow(new CloudImageFallbackException("Marketplace image terms not accepted"));

        testFlow();

        InOrder stackStatusVerify = inOrder(stackUpdater);
        stackStatusVerify.verify(stackUpdater).updateStackStatus(stack, CLUSTER_OPERATION,
                "Preparing image on cloud provider side");
        stackStatusVerify.verify(stackUpdater).updateStackStatus(stack, CLUSTER_OPERATION,
                "Setting up fallback image");
        stackStatusVerify.verify(stackUpdater).updateStackStatus(stack, AVAILABLE,
                "FreeIPA upgrade preparation completed");
        stackStatusVerify.verifyNoMoreInteractions();

        verifyNoInteractions(freeIpaLoadBalancerConfigurationService);
        verify(operationService).completeOperation(eq(ACCOUNT_ID), eq(OPERATION_ID), eq(List.of()), eq(List.of()));
    }

    @Test
    public void testMetadataCollectionFailsAndCleanupHappens() throws Exception {
        stack.setCloudPlatform("AWS");
        when(freeIpaLoadBalancerService.findByStackId(STACK_ID)).thenReturn(Optional.empty());
        when(freeIpaLoadBalancerProvisionCondition.loadBalancerProvisionEnabled(STACK_ID, FreeIpaLoadBalancerType.INTERNAL_NLB)).thenReturn(true);

        LoadBalancer loadBalancer = new LoadBalancer();
        when(freeIpaLoadBalancerConfigurationService.createLoadBalancerConfiguration(eq(STACK_ID), any())).thenReturn(loadBalancer);

        doThrow(new CloudbreakServiceException("Metadata collection failed"))
                .when(freeIpaLoadBalancerMetadataCollectionService).collectLoadBalancerMetadata(any());

        Resource lbResource = createLbResource();
        when(resourceService.findAllByStackId(STACK_ID)).thenReturn(List.of(lbResource));

        testFlow();

        InOrder stackStatusVerify = inOrder(stackUpdater);
        stackStatusVerify.verify(stackUpdater).updateStackStatus(stack, CLUSTER_OPERATION,
                "Preparing image on cloud provider side");
        stackStatusVerify.verify(stackUpdater).updateStackStatus(stack, CLUSTER_OPERATION,
                "Preparing FreeIPA upgrade: creating temporary load balancer");
        stackStatusVerify.verify(stackUpdater).updateStackStatus(stack, CLUSTER_OPERATION,
                "Preparing FreeIPA upgrade: provisioning temporary load balancer");
        stackStatusVerify.verify(stackUpdater).updateStackStatus(stack, CLUSTER_OPERATION,
                "Preparing FreeIPA upgrade: collecting load balancer metadata");
        stackStatusVerify.verify(stackUpdater).updateStackStatus(eq(stack), eq(AVAILABLE), any(String.class));
        stackStatusVerify.verifyNoMoreInteractions();

        verify(freeIpaLoadBalancerCreationService).createLoadBalancer(any());
        verify(freeIpaLoadBalancerMetadataCollectionService).collectLoadBalancerMetadata(any());
        verify(resourceConnector).terminate(eq(ac), eq(cloudStack), any());
        verify(freeIpaLoadBalancerService).delete(STACK_ID);
        verify(resourceService).deleteByStackIdAndNameAndType(eq(STACK_ID), eq("elb-1"),
                eq(com.sequenceiq.common.api.type.ResourceType.ELASTIC_LOAD_BALANCER));
        verify(operationService).failOperation(eq(ACCOUNT_ID), eq(OPERATION_ID), any(String.class), eq(List.of()), any());
    }

    @Test
    public void testAwsWithExistingLbSkipsValidation() {
        stack.setCloudPlatform("AWS");
        when(freeIpaLoadBalancerService.findByStackId(STACK_ID)).thenReturn(Optional.of(new LoadBalancer()));

        testFlow();

        InOrder stackStatusVerify = inOrder(stackUpdater);
        stackStatusVerify.verify(stackUpdater).updateStackStatus(stack, CLUSTER_OPERATION,
                "Preparing image on cloud provider side");
        stackStatusVerify.verify(stackUpdater).updateStackStatus(stack, AVAILABLE,
                "FreeIPA upgrade preparation completed");
        stackStatusVerify.verifyNoMoreInteractions();

        verifyNoInteractions(freeIpaLoadBalancerConfigurationService);
        verify(freeIpaLoadBalancerService, never()).save(any());
        verifyNoInteractions(freeIpaLoadBalancerCreationService);
        verifyNoInteractions(freeIpaLoadBalancerMetadataCollectionService);
        verify(operationService).completeOperation(eq(ACCOUNT_ID), eq(OPERATION_ID), eq(List.of()), eq(List.of()));
    }

    @Test
    public void testAwsWithLbProvisionNotEnabledSkipsLbCreation() {
        stack.setCloudPlatform("AWS");
        when(freeIpaLoadBalancerService.findByStackId(STACK_ID)).thenReturn(Optional.empty());
        when(freeIpaLoadBalancerProvisionCondition.loadBalancerProvisionEnabled(STACK_ID, FreeIpaLoadBalancerType.INTERNAL_NLB)).thenReturn(false);

        testFlow();

        InOrder stackStatusVerify = inOrder(stackUpdater);
        stackStatusVerify.verify(stackUpdater).updateStackStatus(stack, AVAILABLE,
                "FreeIPA upgrade preparation completed");
        stackStatusVerify.verifyNoMoreInteractions();

        verifyNoInteractions(freeIpaLoadBalancerConfigurationService);
        verify(freeIpaLoadBalancerService, never()).save(any());
        verifyNoInteractions(freeIpaLoadBalancerCreationService);
        verifyNoInteractions(freeIpaLoadBalancerMetadataCollectionService);
        verify(operationService).completeOperation(eq(ACCOUNT_ID), eq(OPERATION_ID), eq(List.of()), eq(List.of()));
    }

    @Test
    public void testLbDeletionSuccessPerformsDbCleanup() throws Exception {
        stack.setCloudPlatform("AWS");
        when(freeIpaLoadBalancerService.findByStackId(STACK_ID)).thenReturn(Optional.empty());
        when(freeIpaLoadBalancerProvisionCondition.loadBalancerProvisionEnabled(STACK_ID, FreeIpaLoadBalancerType.INTERNAL_NLB)).thenReturn(true);

        LoadBalancer loadBalancer = new LoadBalancer();
        when(freeIpaLoadBalancerConfigurationService.createLoadBalancerConfiguration(eq(STACK_ID), any())).thenReturn(loadBalancer);

        Resource lbResource = createLbResource();
        when(resourceService.findAllByStackId(STACK_ID)).thenReturn(List.of(lbResource));

        testFlow();

        verify(freeIpaLoadBalancerService).delete(STACK_ID);
        verify(resourceService).deleteByStackIdAndNameAndType(eq(STACK_ID), eq("elb-1"),
                eq(com.sequenceiq.common.api.type.ResourceType.ELASTIC_LOAD_BALANCER));
        verify(operationService).completeOperation(eq(ACCOUNT_ID), eq(OPERATION_ID), eq(List.of()), eq(List.of()));
    }

    private void testFlow() {
        testFlow(false, false);
    }

    private void testFlow(boolean chained, boolean finalChain) {
        FlowIdentifier flowIdentifier = triggerFlow(chained, finalChain);
        letItFlow(flowIdentifier);
        flowFinishedSuccessfully();
    }

    private void flowFinishedSuccessfully() {
        assertTrue(flowRegister.getRunningFlowIds().isEmpty(), "flow has not finished");
    }

    private FlowIdentifier triggerFlow(boolean chained, boolean finalChain) {
        PrepareUpgradeTriggerEvent triggerEvent = new PrepareUpgradeTriggerEvent(
                PrepareUpgradeEvent.PREPARE_UPGRADE_EVENT.event(), STACK_ID, OPERATION_ID, new ImageSettingsRequest(), false, chained, finalChain);
        return ThreadBasedUserCrnProvider.doAs(
                USER_CRN,
                () -> freeIpaFlowManager.notify(triggerEvent.selector(), triggerEvent));
    }

    private Resource createLbResource() {
        Resource resource = new Resource();
        resource.setResourceType(com.sequenceiq.common.api.type.ResourceType.ELASTIC_LOAD_BALANCER);
        resource.setResourceName("elb-1");
        resource.setResourceStatus(com.sequenceiq.common.api.type.CommonStatus.CREATED);
        resource.setAttributes(new Json("{}"));
        return resource;
    }

    private void letItFlow(FlowIdentifier flowIdentifier) {
        int i = 0;
        do {
            i++;
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
            }
        } while (flowRegister.get(flowIdentifier.getPollableId()) != null && i < 30);
    }

    @Profile("integration-test")
    @TestConfiguration
    @Import(value = {
            PrepareUpgradeActions.class,
            PrepareUpgradeLbProvisionHandler.class,
            PrepareUpgradeMetadataCollectionHandler.class,
            PrepareUpgradeLbDeletionHandler.class,
            PrepareUpgradeFailureCleanupHandler.class,
            PrepareUpgradeFlowConfig.class,
            FlowIntegrationTestConfig.class,
            CloudPlatformInitializer.class,
            PrepareImageHandler.class,
            CheckImageHandler.class,
            ResourceToCloudResourceConverter.class,
            ResourceAttributeUtil.class,
            FreeIpaFailedFlowAnalyzer.class,
            FreeIpaValidationProperties.class
    })
    static class Config {

    }
}
