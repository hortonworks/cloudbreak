package com.sequenceiq.environment.service.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Executors;

import jakarta.inject.Inject;
import jakarta.ws.rs.client.Client;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sequenceiq.authorization.service.OwnerAssignmentService;
import com.sequenceiq.cloudbreak.auth.ThreadBasedUserCrnProvider;
import com.sequenceiq.cloudbreak.auth.altus.EntitlementService;
import com.sequenceiq.cloudbreak.auth.crn.CrnTestUtil;
import com.sequenceiq.cloudbreak.auth.crn.RegionAwareCrnGenerator;
import com.sequenceiq.cloudbreak.auth.crn.RegionAwareInternalCrnGenerator;
import com.sequenceiq.cloudbreak.auth.crn.RegionAwareInternalCrnGeneratorFactory;
import com.sequenceiq.cloudbreak.auth.security.CrnUserDetailsService;
import com.sequenceiq.cloudbreak.cloud.CloudConnector;
import com.sequenceiq.cloudbreak.cloud.CredentialConnector;
import com.sequenceiq.cloudbreak.cloud.event.credential.CredentialExperiencePolicyRequest;
import com.sequenceiq.cloudbreak.cloud.event.credential.CredentialExperiencePolicyResult;
import com.sequenceiq.cloudbreak.cloud.event.credential.CredentialPrerequisitesRequest;
import com.sequenceiq.cloudbreak.cloud.event.credential.CredentialPrerequisitesResult;
import com.sequenceiq.cloudbreak.cloud.event.model.EventStatus;
import com.sequenceiq.cloudbreak.cloud.handler.CredentialPrerequisitesHandler;
import com.sequenceiq.cloudbreak.cloud.init.CloudPlatformConnectors;
import com.sequenceiq.cloudbreak.cloud.init.CloudPlatformInitializer;
import com.sequenceiq.cloudbreak.cloud.model.CloudPlatformVariant;
import com.sequenceiq.cloudbreak.cloud.response.AwsCredentialPrerequisites;
import com.sequenceiq.cloudbreak.cloud.response.AzureCredentialPrerequisites;
import com.sequenceiq.cloudbreak.cloud.response.CredentialPrerequisitesResponse;
import com.sequenceiq.cloudbreak.cloud.response.GcpCredentialPrerequisites;
import com.sequenceiq.cloudbreak.common.metrics.CommonMetricService;
import com.sequenceiq.cloudbreak.common.service.Clock;
import com.sequenceiq.cloudbreak.common.service.TransactionMetricsService;
import com.sequenceiq.cloudbreak.common.service.TransactionService;
import com.sequenceiq.cloudbreak.concurrent.CommonExecutorServiceFactory;
import com.sequenceiq.cloudbreak.config.ConversionConfig;
import com.sequenceiq.cloudbreak.eventbus.ErrorHandlerAwareReactorEventFactory;
import com.sequenceiq.cloudbreak.ha.NodeConfig;
import com.sequenceiq.cloudbreak.message.CloudbreakMessagesService;
import com.sequenceiq.cloudbreak.quartz.configuration.scheduler.TransactionalScheduler;
import com.sequenceiq.cloudbreak.service.secret.service.SecretService;
import com.sequenceiq.environment.authorization.EnvironmentCredentialFiltering;
import com.sequenceiq.environment.credential.reactor.handler.CredentialExperiencePolicyHandler;
import com.sequenceiq.environment.credential.repository.CredentialRepository;
import com.sequenceiq.environment.credential.service.AzureCredentialCertificateService;
import com.sequenceiq.environment.credential.service.CloudPlatformRequestProvider;
import com.sequenceiq.environment.credential.service.CredentialCreateService;
import com.sequenceiq.environment.credential.service.CredentialDeleteService;
import com.sequenceiq.environment.credential.service.CredentialEntitlementService;
import com.sequenceiq.environment.credential.service.CredentialNotificationService;
import com.sequenceiq.environment.credential.service.CredentialPrerequisiteService;
import com.sequenceiq.environment.credential.service.CredentialRetrievalService;
import com.sequenceiq.environment.credential.service.CredentialService;
import com.sequenceiq.environment.credential.service.CredentialUpdateService;
import com.sequenceiq.environment.credential.service.ServiceProviderCredentialAdapter;
import com.sequenceiq.environment.credential.v1.CredentialV1Controller;
import com.sequenceiq.environment.credential.v1.converter.CreateCredentialRequestToCredentialConverter;
import com.sequenceiq.environment.credential.v1.converter.CredentialToCredentialV1ResponseConverter;
import com.sequenceiq.environment.credential.v1.converter.EditCredentialRequestToCredentialConverter;
import com.sequenceiq.environment.credential.v1.converter.aws.AwsCredentialV1ParametersToAwsCredentialAttributesConverter;
import com.sequenceiq.environment.credential.v1.converter.azure.AzureCredentialRequestParametersToAzureCredentialAttributesConverter;
import com.sequenceiq.environment.credential.v1.converter.gcp.GcpCredentialV1ParametersToGcpCredentialAttributesConverter;
import com.sequenceiq.environment.credential.validation.CredentialValidator;
import com.sequenceiq.environment.environment.flow.EnvEventParameterFactory;
import com.sequenceiq.environment.environment.flow.EnvironmentFlowInformation;
import com.sequenceiq.environment.environment.service.EnvironmentService;
import com.sequenceiq.environment.environment.verification.PolicyValidationErrorResponseConverter;
import com.sequenceiq.environment.experience.api.LiftieApi;
import com.sequenceiq.environment.experience.common.CommonExperienceConnectorService;
import com.sequenceiq.environment.experience.policy.response.ExperiencePolicyResponse;
import com.sequenceiq.environment.experience.policy.response.ProviderPolicyResponse;
import com.sequenceiq.environment.metrics.EnvironmentMetricService;
import com.sequenceiq.environment.user.UserPreferences;
import com.sequenceiq.environment.user.UserPreferencesRepository;
import com.sequenceiq.environment.user.UserPreferencesService;
import com.sequenceiq.flow.core.FlowEventListener;
import com.sequenceiq.flow.core.edh.FlowUsageSender;
import com.sequenceiq.flow.core.listener.FlowEventCommonListener;
import com.sequenceiq.flow.core.metrics.FlowMetricSender;
import com.sequenceiq.flow.core.stats.FlowOperationStatisticsPersister;
import com.sequenceiq.flow.core.stats.FlowOperationStatisticsService;
import com.sequenceiq.flow.repository.FlowCancelRepository;
import com.sequenceiq.flow.repository.FlowChainLogRepository;
import com.sequenceiq.flow.repository.FlowLogRepository;
import com.sequenceiq.freeipa.api.v1.freeipa.stack.FreeIpaV1Endpoint;
import com.sequenceiq.notification.HttpWebSocketNotificationSenderService;
import com.sequenceiq.notification.WebSocketNotificationService;

import io.micrometer.core.instrument.MeterRegistry;

@ExtendWith({SpringExtension.class, MockitoExtension.class})
// LENIENT because this class has stubs that STRICT_STUBS rejects; Boot 4 dropped the listener that
// used to apply lenient stubbing (CB-35263).
@MockitoSettings(strictness = Strictness.LENIENT)
public class CredentialExperienceTest {

    private static final String MINIMAL_POLICY = "minimalPolicy";

    private static final String COMMON_POLICY = "p";

    private static final String LIFTIE_POLICY = "l";

    private static final String ASTERISK = "asterisk";

    private static final String UUID = java.util.UUID.randomUUID().toString();

    private static final String USER_CRN = "crn:altus:iam:us-west-1:" + UUID + ":user:" + UUID;

    @MockitoBean
    private EntitlementService entitlementService;

    @MockitoBean
    private CloudPlatformConnectors cloudPlatformConnectors;

    @MockitoBean
    private CommonExperienceConnectorService commonExperienceConnectorService;

    @MockitoBean
    private LiftieApi liftieApi;

    @MockitoBean
    private UserPreferencesRepository userPreferencesRepository;

    @Mock
    private CloudConnector connector;

    @Mock
    private CredentialConnector credentialConnector;

    @Inject
    private CredentialV1Controller credentialV1Controller;

    @MockitoBean
    private RegionAwareCrnGenerator regionAwareCrnGenerator;

    @MockitoBean
    private PolicyValidationErrorResponseConverter policyValidationErrorResponseConverter;

    @MockitoBean
    private FlowOperationStatisticsPersister flowOperationStatisticsPersister;

    @MockitoBean
    private CrnUserDetailsService crnUserDetailsService;

    @MockitoBean
    private NodeConfig nodeConfig;

    @MockitoBean
    private MeterRegistry meterRegistry;

    @MockitoBean
    private ObjectMapper objectMapper;

    @MockitoBean
    private FlowCancelRepository flowCancelRepository;

    @MockitoBean
    private FlowUsageSender flowUsageSender;

    @MockitoBean
    private FlowEventListener flowEventListener;

    @MockitoBean
    private CloudPlatformRequestProvider cloudPlatformRequestProvider;

    @MockitoBean
    private RegionAwareInternalCrnGeneratorFactory regionAwareInternalCrnGeneratorFactory;

    @Mock
    private RegionAwareInternalCrnGenerator regionAwareInternalCrnGenerator;

    @Mock
    private CredentialPrerequisitesRequest credentialPrerequisitesRequest;

    @Mock
    private CredentialPrerequisitesResult credentialPrerequisitesResult;

    @Mock
    private CredentialExperiencePolicyRequest credentialExperiencePolicyRequest;

    private CredentialExperiencePolicyResult credentialExperiencePolicyResult;

    @MockitoBean
    private CredentialRepository credentialRepository;

    @MockitoBean
    private FlowLogRepository flowLogRepository;

    @MockitoBean
    private FlowChainLogRepository flowChainLogRepository;

    @MockitoBean
    private CredentialValidator credentialValidator;

    @MockitoBean
    private ServiceProviderCredentialAdapter serviceProviderCredentialAdapter;

    @MockitoBean
    private OwnerAssignmentService ownerAssignmentService;

    @MockitoBean
    private CredentialToCredentialV1ResponseConverter credentialToCredentialV1ResponseConverter;

    @MockitoBean
    private CredentialDeleteService credentialDeleteService;

    @MockitoBean
    private EnvironmentCredentialFiltering environmentCredentialFiltering;

    @MockitoBean
    private WebSocketNotificationService webSocketNotificationService;

    @MockitoBean
    private Client client;

    @MockitoBean
    private SecretService secretService;

    @MockitoBean
    private FreeIpaV1Endpoint freeIpaV1Endpoint;

    @MockitoBean
    private EnvironmentService environmentService;

    @MockitoBean
    private TransactionalScheduler scheduler;

    @MockitoBean
    private FlowOperationStatisticsService flowOperationStatisticsService;

    @MockitoBean
    private CreateCredentialRequestToCredentialConverter createCredentialRequestToCredentialConverter;

    @MockitoBean
    private AwsCredentialV1ParametersToAwsCredentialAttributesConverter awsCredentialV1ParametersToAwsCredentialAttributesConverter;

    @MockitoBean
    private AzureCredentialRequestParametersToAzureCredentialAttributesConverter azureCredentialRequestParametersToAzureCredentialAttributesConverter;

    @MockitoBean
    private AzureCredentialCertificateService azureCredentialCertificateService;

    @MockitoBean
    private GcpCredentialV1ParametersToGcpCredentialAttributesConverter gcpCredentialV1ParametersToGcpCredentialAttributesConverter;

    @MockitoBean
    private EditCredentialRequestToCredentialConverter editCredentialRequestToCredentialConverter;

    @BeforeEach
    public void setup() throws InterruptedException {
        when(userPreferencesRepository.save(any())).thenReturn(new UserPreferences("xid", "audit-xid", "user"));

        when(cloudPlatformConnectors.get(any(CloudPlatformVariant.class))).thenReturn(connector);
        when(cloudPlatformConnectors.getDefault(any())).thenReturn(connector);
        when(connector.credentials()).thenReturn(credentialConnector);
        when(credentialPrerequisitesRequest.selector()).thenReturn("selector");
        when(credentialPrerequisitesRequest.await()).thenReturn(credentialPrerequisitesResult);
        when(credentialPrerequisitesResult.getStatus()).thenReturn(EventStatus.OK);
        when(cloudPlatformRequestProvider.getCredentialPrerequisitesRequest(any(), any(), any(), any(), any(), anyBoolean()))
                .thenReturn(credentialPrerequisitesRequest);

        Map<String, String> experiencePolicies = new HashMap<>();
        experiencePolicies.put("Data Warehouses", COMMON_POLICY);
        experiencePolicies.put("Kubernetes cluster manager", LIFTIE_POLICY);
        credentialExperiencePolicyResult = new CredentialExperiencePolicyResult(0L, experiencePolicies);
        when(credentialExperiencePolicyRequest.selector()).thenReturn("selector");
        when(credentialExperiencePolicyRequest.await()).thenReturn(credentialExperiencePolicyResult);

        when(cloudPlatformRequestProvider.getCredentialExperiencePolicyRequest(any())).thenReturn(credentialExperiencePolicyRequest);

        CrnTestUtil.mockCrnGenerator(regionAwareCrnGenerator);
    }

    @Test
    public void testAwsPoliciesArePresent() {
        when(regionAwareInternalCrnGenerator.getInternalCrnForServiceAsString()).thenReturn("crn");
        when(regionAwareInternalCrnGeneratorFactory.iam()).thenReturn(regionAwareInternalCrnGenerator);
        CredentialPrerequisitesResponse res = testSkeleton("AWS", Boolean.TRUE);
        assertNotNull(res.getAws().getPolicies());
        assertEquals(3, res.getAws().getPolicies().size());
        assertTrue(res.getAws().getPolicies().containsKey("Environment"));
        assertTrue(res.getAws().getPolicies().containsKey("Data Warehouses"));
        assertTrue(res.getAws().getPolicies().containsKey("Kubernetes cluster manager"));
        assertTrue(res.getAws().getPolicies().get("Environment").equals(MINIMAL_POLICY));
        assertTrue(res.getAws().getPolicies().get("Data Warehouses").equals(COMMON_POLICY));
        assertTrue(res.getAws().getPolicies().get("Kubernetes cluster manager").equals(LIFTIE_POLICY));
    }

    @Test
    public void testAwsEntitlementDisabled() {
        CredentialPrerequisitesResponse res = testSkeleton("AWS", Boolean.FALSE);
        assertNotNull(res.getAws().getPolicies());
        assertEquals(1, res.getAws().getPolicies().size());

        verify(commonExperienceConnectorService, never()).collectPolicy(anyString(), anyString());
        assertTrue(res.getAws().getPolicies().containsKey("Environment"));
        assertTrue(res.getAws().getPolicies().get("Environment").equals(MINIMAL_POLICY));
    }

    @Test
    public void testAzureEntitlementAllowed() {
        CredentialPrerequisitesResponse res = testSkeleton("AZURE", Boolean.FALSE);
        assertNotNull(res.getAzure().getPolicies());
        assertEquals(0, res.getAzure().getPolicies().size());

        verify(commonExperienceConnectorService, never()).collectPolicy(anyString(), anyString());
    }

    private CredentialPrerequisitesResponse testSkeleton(String cloudProvider, Boolean entitlementEnabled) {

        when(credentialPrerequisitesResult.getCredentialPrerequisitesResponse()).thenReturn(getCredentialPrerequisitesResponse(cloudProvider, ASTERISK));
        when(credentialConnector.getPrerequisites(any(), any(), any(), any(), any(), anyBoolean()))
                .thenReturn(getCredentialPrerequisitesResponse(cloudProvider, ASTERISK));

        when(entitlementService.awsRestrictedPolicy(anyString())).thenReturn(entitlementEnabled);

        when(commonExperienceConnectorService.collectPolicy(anyString(), anyString())).thenReturn(getExperiencePolicyJson(cloudProvider, COMMON_POLICY));
        when(liftieApi.getPolicy(anyString())).thenReturn(getExperiencePolicyJson(cloudProvider, LIFTIE_POLICY));

        return ThreadBasedUserCrnProvider.doAs(USER_CRN, () -> credentialV1Controller.getPrerequisitesForCloudPlatform(cloudProvider, false, "addr"));
    }

    private ExperiencePolicyResponse getExperiencePolicyJson(String cloudProvider, String policy) {
        ExperiencePolicyResponse value = new ExperiencePolicyResponse();
        ProviderPolicyResponse policies = new ProviderPolicyResponse();
        policies.setPolicy(policy);
        switch (cloudProvider) {
            case "AWS":
                value.setAws(policies);
                break;
            case "AZURE":
                value.setAzure(policies);
                break;
            default:
        }
        return value;
    }

    private CredentialPrerequisitesResponse getCredentialPrerequisitesResponse(String cloudProvider, String policy) {
        CredentialPrerequisitesResponse response = new CredentialPrerequisitesResponse();
        switch (cloudProvider) {
            case "AWS":
                response.setAws(new AwsCredentialPrerequisites());
                response.getAws().setPolicyJson(policy);
                response.getAws().setPolicies(Map.of("Environment", MINIMAL_POLICY));
                break;
            case "AZURE":
                response.setAzure(new AzureCredentialPrerequisites());
                response.getAzure().setRoleDefitionJson(policy);
                break;
            case "GCP":
                response.setGcp(new GcpCredentialPrerequisites());
                break;
            default:
        }
        return response;
    }

    @Configuration
    @Import({CredentialPrerequisiteService.class,
            CredentialService.class,
            FlowEventCommonListener.class,
            FlowMetricSender.class,
            CommonMetricService.class,
            CredentialNotificationService.class,
            CredentialCreateService.class,
            CredentialUpdateService.class,
            CredentialRetrievalService.class,
            CredentialV1Controller.class,
            CreateCredentialRequestToCredentialConverter.class,
            AwsCredentialV1ParametersToAwsCredentialAttributesConverter.class,
            AzureCredentialRequestParametersToAzureCredentialAttributesConverter.class,
            AzureCredentialCertificateService.class,
            GcpCredentialV1ParametersToGcpCredentialAttributesConverter.class,
            EditCredentialRequestToCredentialConverter.class,
            EnvironmentFlowInformation.class,
            EnvironmentMetricService.class,
            EnvEventParameterFactory.class,
            UserPreferencesService.class,
            CredentialPrerequisitesHandler.class,
            CredentialExperiencePolicyHandler.class,
            CloudbreakMessagesService.class,
            CredentialEntitlementService.class,
            CloudPlatformInitializer.class,
            ConversionConfig.class,
            TransactionService.class,
            TransactionMetricsService.class,
            Clock.class,
            HttpWebSocketNotificationSenderService.class,
            ErrorHandlerAwareReactorEventFactory.class
    })
    @ComponentScan(basePackages = {
            "com.sequenceiq.flow",
            "com.sequenceiq.environment.experience"
    })
    @EnableConfigurationProperties
    static class Config {

        @Bean
        public CommonExecutorServiceFactory commonExecutorServiceFactory() {
            CommonExecutorServiceFactory commonExecutorServiceFactory = mock(CommonExecutorServiceFactory.class);
            when(commonExecutorServiceFactory.newThreadPoolExecutorService(any(), any(), anyInt(), anyInt(), anyLong(), any(), any(), any(), any())).thenReturn(
                    Executors.newCachedThreadPool());
            return commonExecutorServiceFactory;
        }
    }

}
