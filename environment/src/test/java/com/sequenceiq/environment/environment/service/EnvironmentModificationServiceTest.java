package com.sequenceiq.environment.environment.service;

import static com.sequenceiq.common.model.CredentialType.ENVIRONMENT;
import static com.sequenceiq.environment.environment.service.EnvironmentTestData.ENVIRONMENT_NAME;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

import jakarta.inject.Inject;
import jakarta.ws.rs.BadRequestException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import com.sequenceiq.cloudbreak.auth.ThreadBasedUserCrnProvider;
import com.sequenceiq.cloudbreak.cloud.model.CloudSubnet;
import com.sequenceiq.cloudbreak.cloud.model.encryption.CreatedDiskEncryptionSet;
import com.sequenceiq.cloudbreak.common.json.Json;
import com.sequenceiq.cloudbreak.event.ResourceEvent;
import com.sequenceiq.cloudbreak.exception.FlowsAlreadyRunningException;
import com.sequenceiq.cloudbreak.validation.ValidationResult;
import com.sequenceiq.environment.api.v1.environment.model.request.EnvironmentMaintenanceWindowScheduleEditRequest;
import com.sequenceiq.environment.credential.domain.Credential;
import com.sequenceiq.environment.credential.service.CredentialService;
import com.sequenceiq.environment.environment.domain.Environment;
import com.sequenceiq.environment.environment.domain.EnvironmentAuthentication;
import com.sequenceiq.environment.environment.domain.EnvironmentTags;
import com.sequenceiq.environment.environment.dto.AuthenticationDto;
import com.sequenceiq.environment.environment.dto.AuthenticationDtoConverter;
import com.sequenceiq.environment.environment.dto.EnvironmentChangeCredentialDto;
import com.sequenceiq.environment.environment.dto.EnvironmentDto;
import com.sequenceiq.environment.environment.dto.EnvironmentDtoConverter;
import com.sequenceiq.environment.environment.dto.EnvironmentEditDto;
import com.sequenceiq.environment.environment.dto.EnvironmentTagsDtoConverter;
import com.sequenceiq.environment.environment.dto.SecurityAccessDto;
import com.sequenceiq.environment.environment.dto.UpdateAzureResourceEncryptionDto;
import com.sequenceiq.environment.environment.dto.dataservices.AzureDataServiceParameters;
import com.sequenceiq.environment.environment.dto.dataservices.EnvironmentDataServices;
import com.sequenceiq.environment.environment.dto.telemetry.EnvironmentFeatures;
import com.sequenceiq.environment.environment.dto.telemetry.EnvironmentTelemetry;
import com.sequenceiq.environment.environment.encryption.EnvironmentEncryptionService;
import com.sequenceiq.environment.environment.flow.EnvironmentReactorFlowManager;
import com.sequenceiq.environment.environment.repository.EnvironmentRepository;
import com.sequenceiq.environment.environment.service.freeipa.FreeIpaService;
import com.sequenceiq.environment.environment.validation.EnvironmentFlowValidatorService;
import com.sequenceiq.environment.environment.validation.EnvironmentValidatorService;
import com.sequenceiq.environment.environment.validation.validators.EnvironmentTagUpdatePermissionService;
import com.sequenceiq.environment.events.EventSenderService;
import com.sequenceiq.environment.exception.EnvironmentTagUpdatePermissionMissingException;
import com.sequenceiq.environment.maintenancewindow.EnvironmentMaintenanceWindowScheduleService;
import com.sequenceiq.environment.network.NetworkService;
import com.sequenceiq.environment.network.dao.domain.AwsNetwork;
import com.sequenceiq.environment.network.dao.domain.BaseNetwork;
import com.sequenceiq.environment.network.dto.NetworkDto;
import com.sequenceiq.environment.parameter.dto.AwsParametersDto;
import com.sequenceiq.environment.parameter.dto.AzureResourceEncryptionParametersDto;
import com.sequenceiq.environment.parameter.dto.GcpParametersDto;
import com.sequenceiq.environment.parameter.dto.GcpResourceEncryptionParametersDto;
import com.sequenceiq.environment.parameter.dto.ParametersDto;
import com.sequenceiq.environment.parameters.dao.domain.AwsParameters;
import com.sequenceiq.environment.parameters.dao.domain.AzureParameters;
import com.sequenceiq.environment.parameters.dao.domain.BaseParameters;
import com.sequenceiq.environment.parameters.dao.domain.GcpParameters;
import com.sequenceiq.environment.parameters.dao.repository.AzureParametersRepository;
import com.sequenceiq.environment.parameters.service.ParametersService;
import com.sequenceiq.environment.proxy.domain.ProxyConfig;
import com.sequenceiq.environment.proxy.service.ProxyConfigModificationService;
import com.sequenceiq.environment.proxy.service.ProxyConfigService;
import com.sequenceiq.flow.api.model.FlowIdentifier;
import com.sequenceiq.flow.api.model.FlowType;
import com.sequenceiq.flow.core.FlowLogService;
import com.sequenceiq.flow.domain.FlowLogIdWithTypeAndTimestamp;
import com.sequenceiq.flow.service.FlowNameFormatService;
import com.sequenceiq.freeipa.api.v1.dns.DnsV1Endpoint;
import com.sequenceiq.freeipa.api.v1.dns.model.AddDnsZoneForSubnetsResponse;
import com.sequenceiq.freeipa.api.v1.freeipa.stack.model.describe.DescribeFreeIpaResponse;
import com.sequenceiq.maintenance.api.model.MaintenanceRecurrenceKind;
import com.sequenceiq.maintenance.api.v1.schedule.model.response.MaintenanceWindowScheduleResponse;

@ExtendWith({SpringExtension.class, MockitoExtension.class})
// LENIENT because this class has stubs that STRICT_STUBS rejects; Boot 4 dropped the listener that
// used to apply lenient stubbing (CB-35263).
@MockitoSettings(strictness = Strictness.LENIENT)
class EnvironmentModificationServiceTest {

    private static final String ACCOUNT_ID = "accid";

    private static final String USER = UUID.randomUUID().toString();

    private static final String CRN = "crn:altus:iam:us-west-1:" + ACCOUNT_ID + ":user:" + USER;

    private static final String INTERNAL_ACTOR_CRN = "crn:altus:iam:us-west-1:altus:user:__internal__actor__";

    private static final Long ENVIRONMENT_ID = 1L;

    @Inject
    private EnvironmentModificationService environmentModificationServiceUnderTest;

    @MockitoBean
    private EnvironmentDtoConverter environmentDtoConverter;

    @MockitoBean
    private EnvironmentRepository environmentRepository;

    @MockitoBean
    private EnvironmentService environmentService;

    @MockitoBean
    private CredentialService credentialService;

    @MockitoBean
    private NetworkService networkService;

    @MockitoBean
    private AuthenticationDtoConverter authenticationDtoConverter;

    @MockitoBean
    private ParametersService parametersService;

    @MockitoBean
    private EnvironmentFlowValidatorService environmentFlowValidatorService;

    @MockitoBean
    private EnvironmentResourceService environmentResourceService;

    @MockitoBean
    private EnvironmentEncryptionService environmentEncryptionService;

    @MockitoBean
    private AzureParametersRepository azureParametersRepository;

    @MockitoBean
    private DnsV1Endpoint dnsV1Endpoint;

    @MockitoBean
    private ProxyConfigService proxyConfigService;

    @MockitoBean
    private ProxyConfigModificationService proxyConfigModificationService;

    @MockitoBean
    private EnvironmentReactorFlowManager environmentReactorFlowManager;

    @MockitoBean
    private EnvironmentTagsDtoConverter environmentTagsDtoConverter;

    @MockitoBean
    private FreeIpaService freeIpaService;

    @MockitoBean
    private ClusterAvailabilityValidator clusterAvailabilityValidator;

    @MockitoBean
    private EventSenderService eventSenderService;

    @MockitoBean
    private EnvironmentValidatorService validatorService;

    @MockitoBean
    private EnvironmentTagUpdatePermissionService environmentTagUpdatePermissionService;

    @MockitoBean
    private FlowLogService flowLogService;

    @MockitoBean
    private FlowNameFormatService flowNameFormatService;

    @MockitoBean
    private ObjectProvider<EnvironmentMaintenanceWindowScheduleService> maintenanceWindowScheduleService;

    @MockitoBean
    private EnvironmentMaintenanceWindowScheduleService environmentMaintenanceWindowScheduleService;

    @Mock
    private ValidationResult.ValidationResultBuilder validationResultBuilder;

    @Mock
    private ValidationResult validationResult;

    @BeforeEach
    void stubEnvironmentSave() {
        when(environmentService.save(any(Environment.class))).thenAnswer(invocation -> invocation.getArgument(0));
        lenient().doAnswer(invocation -> {
            invocation.<Consumer<EnvironmentMaintenanceWindowScheduleService>>getArgument(0)
                    .accept(environmentMaintenanceWindowScheduleService);
            return null;
        }).when(maintenanceWindowScheduleService).ifAvailable(any());
    }

    @Test
    void editByName() {
        EnvironmentEditDto environmentDto = EnvironmentEditDto.builder()
                .withAccountId(ACCOUNT_ID)
                .build();
        environmentModificationServiceUnderTest.edit(environmentMock(), environmentDto);
        verify(environmentService).save(any());
    }

    @Test
    void editByNameDescriptionChange() {
        final String description = "test";
        EnvironmentEditDto environmentDto = EnvironmentEditDto.builder()
                .withAccountId(ACCOUNT_ID)
                .withDescription(description)
                .build();
        environmentModificationServiceUnderTest.edit(environmentMock(), environmentDto);

        ArgumentCaptor<Environment> environmentArgumentCaptor = ArgumentCaptor.forClass(Environment.class);
        verify(environmentService).save(environmentArgumentCaptor.capture());
        assertEquals(description, environmentArgumentCaptor.getValue().getDescription());
    }

    @Test
    void editByNameNetworkChange() {
        NetworkDto network = NetworkDto.builder().build();
        EnvironmentEditDto environmentDto = EnvironmentEditDto.builder()
                .withAccountId(ACCOUNT_ID)
                .withNetwork(network)
                .build();
        when(networkService.findByEnvironment(any())).thenReturn(Optional.empty());
        when(networkService.saveNetwork(any(), any(), anyString(), any(), any())).thenReturn(new AwsNetwork());

        environmentModificationServiceUnderTest.edit(environmentMock(), environmentDto);

        ArgumentCaptor<Environment> environmentArgumentCaptor = ArgumentCaptor.forClass(Environment.class);
        verify(environmentService).save(environmentArgumentCaptor.capture());
    }

    @Test
    void editByNameAuthenticationChange() {
        EnvironmentEditDto environmentEditDto = EnvironmentEditDto.builder()
                .withAccountId(ACCOUNT_ID)
                .build();
        Environment environment = new Environment();
        EnvironmentDto environmentDto = new EnvironmentDto();

        when(environmentDtoConverter.environmentToDto(environment)).thenReturn(environmentDto);
        when(environmentService.save(environment)).thenReturn(environment);

        EnvironmentDto actual = environmentModificationServiceUnderTest.edit(environment, environmentEditDto);

        ArgumentCaptor<Environment> environmentArgumentCaptor = ArgumentCaptor.forClass(Environment.class);
        verify(environmentService).save(environmentArgumentCaptor.capture());
        assertEquals(actual, environmentDto);
    }

    @Test
    void editByNameSecurityAccessChange() {
        SecurityAccessDto securityAccessDto = SecurityAccessDto.builder().withCidr("test").build();
        EnvironmentEditDto environmentDto = EnvironmentEditDto.builder()
                .withAccountId(ACCOUNT_ID)
                .withSecurityAccess(securityAccessDto)
                .build();
        Environment environment = new Environment();
        when(environmentService.getValidatorService()).thenReturn(validatorService);
        when(validatorService.validateSecurityAccessModification(any(), any())).thenReturn(validationResult);
        when(validatorService.validateSecurityGroups(any(), any())).thenReturn(validationResult);

        environmentModificationServiceUnderTest.edit(environment, environmentDto);

        ArgumentCaptor<Environment> environmentArgumentCaptor = ArgumentCaptor.forClass(Environment.class);
        verify(environmentService).save(environmentArgumentCaptor.capture());
        verify(environmentService).editSecurityAccess(eq(environment), eq(securityAccessDto));
    }

    @Test
    void editByNameSecurityAccessChangeHasSecurityAccessError() {
        ValidationResult validationResultError = ValidationResult.builder().error("sec access error").build();
        SecurityAccessDto securityAccessDto = SecurityAccessDto.builder().withCidr("test").build();
        EnvironmentEditDto environmentDto = EnvironmentEditDto.builder()
                .withAccountId(ACCOUNT_ID)
                .withSecurityAccess(securityAccessDto)
                .build();
        Environment environment = new Environment();
        when(environmentService.getValidatorService()).thenReturn(validatorService);
        when(validatorService.validateSecurityAccessModification(any(), any())).thenReturn(validationResultError);

        BadRequestException actual = assertThrows(BadRequestException.class,
                () -> environmentModificationServiceUnderTest.edit(environmentMock(), environmentDto));

        assertEquals("sec access error", actual.getMessage());
        verify(environmentService, times(0)).editSecurityAccess(eq(environment), eq(securityAccessDto));
    }

    @Test
    void editByNameSecurityAccessChangeHasSecurityGroupsError() {
        ValidationResult validationResultError = ValidationResult.builder().error("sec group error").build();
        SecurityAccessDto securityAccessDto = SecurityAccessDto.builder().withCidr("test").build();
        EnvironmentEditDto environmentDto = EnvironmentEditDto.builder()
                .withAccountId(ACCOUNT_ID)
                .withSecurityAccess(securityAccessDto)
                .build();
        Environment environment = new Environment();
        when(environmentService.getValidatorService()).thenReturn(validatorService);
        when(validatorService.validateSecurityAccessModification(any(), any())).thenReturn(validationResult);
        when(validatorService.validateSecurityGroups(any(), any())).thenReturn(validationResultError);

        BadRequestException actual = assertThrows(BadRequestException.class,
                () -> environmentModificationServiceUnderTest.edit(environmentMock(), environmentDto));

        assertEquals("sec group error", actual.getMessage());
        verify(environmentService, times(0)).editSecurityAccess(eq(environment), eq(securityAccessDto));
    }

    @Test
    void editByNameAwsFreeIpaSpotPercentageIsNotModified() {
        EnvironmentEditDto environmentDto = EnvironmentEditDto.builder()
                .withAccountId(ACCOUNT_ID)
                .withParameters(ParametersDto.builder()
                        .withAwsParametersDto(AwsParametersDto.builder()
                                .withFreeIpaSpotPercentage(50)
                                .build())
                        .build())
                .build();
        Environment environment = new Environment();
        AwsParameters awsParameters = new AwsParameters();
        int originalFreeIpaSpotPercentage = 100;
        awsParameters.setFreeIpaSpotPercentage(originalFreeIpaSpotPercentage);
        environment.setParameters(awsParameters);

        environmentModificationServiceUnderTest.edit(environment, environmentDto);

        ArgumentCaptor<Environment> environmentArgumentCaptor = ArgumentCaptor.forClass(Environment.class);
        verify(environmentService).save(environmentArgumentCaptor.capture());
        Environment result = environmentArgumentCaptor.getValue();

        AwsParameters newAwsParameters = (AwsParameters) result.getParameters();
        assertEquals(originalFreeIpaSpotPercentage, newAwsParameters.getFreeIpaSpotPercentage());
    }

    @Test
    void editByCrn() {
        EnvironmentEditDto environmentDto = EnvironmentEditDto.builder()
                .withAccountId(ACCOUNT_ID)
                .build();

        environmentModificationServiceUnderTest.edit(environmentMock(), environmentDto);
        verify(environmentService).save(any());
    }

    @Test
    void editByNameParametersNotExisted() {
        ParametersDto parameters = ParametersDto.builder()
                .withAccountId(ACCOUNT_ID)
                .withAwsParametersDto(AwsParametersDto.builder()
                        .build())
                .build();
        EnvironmentEditDto environmentDto = EnvironmentEditDto.builder()
                .withAccountId(ACCOUNT_ID)
                .withParameters(parameters)
                .build();
        Environment environment = new Environment();
        environment.setAccountId(ACCOUNT_ID);
        BaseParameters baseParameters = new AwsParameters();

        when(parametersService.saveParameters(environment, parameters)).thenReturn(baseParameters);

        environmentModificationServiceUnderTest.edit(environment, environmentDto);

        verify(parametersService).saveParameters(environment, parameters);
        assertEquals(baseParameters, environment.getParameters());
    }

    @Test
    void editByNameParametersExistedAndValid() {
        ParametersDto parameters = ParametersDto.builder()
                .withAccountId(ACCOUNT_ID)
                .withAwsParametersDto(AwsParametersDto.builder()
                        .build())
                .build();
        EnvironmentEditDto environmentDto = EnvironmentEditDto.builder()
                .withAccountId(ACCOUNT_ID)
                .withParameters(parameters)
                .build();
        Environment environment = new Environment();
        environment.setAccountId(ACCOUNT_ID);
        AwsParameters awsParameters = new AwsParameters();
        BaseParameters baseParameters = awsParameters;
        when(environmentService.getValidatorService()).thenReturn(validatorService);
        when(environmentFlowValidatorService.validateParameters(any(), any())).thenReturn(validationResult);
        when(validationResult.hasError()).thenReturn(false);
        when(parametersService.findByEnvironment(any())).thenReturn(Optional.of(baseParameters));
        when(parametersService.saveParameters(environment, parameters)).thenReturn(baseParameters);

        environmentModificationServiceUnderTest.edit(environment, environmentDto);

        verify(parametersService).saveParameters(environment, parameters);
        assertEquals(baseParameters, environment.getParameters());
    }

    @Test
    void editByNameParametersExistedAndNotValid() {
        ParametersDto parameters = ParametersDto.builder()
                .withAccountId(ACCOUNT_ID)
                .withAwsParametersDto(AwsParametersDto.builder()
                        .build())
                .build();
        EnvironmentEditDto environmentDto = EnvironmentEditDto.builder()
                .withAccountId(ACCOUNT_ID)
                .withParameters(parameters)
                .build();
        Environment environment = new Environment();
        environment.setAccountId(ACCOUNT_ID);
        AwsParameters awsParameters = new AwsParameters();
        BaseParameters baseParameters = awsParameters;
        when(environmentService.getValidatorService()).thenReturn(validatorService);
        when(environmentFlowValidatorService.validateParameters(any(), any())).thenReturn(validationResult);
        when(validationResult.hasError()).thenReturn(true);
        when(parametersService.findByEnvironment(any())).thenReturn(Optional.of(baseParameters));
        when(parametersService.saveParameters(environment, parameters)).thenReturn(baseParameters);

        assertThrows(BadRequestException.class, () -> environmentModificationServiceUnderTest.edit(environmentMock(), environmentDto));

        verify(parametersService, never()).saveParameters(environment, parameters);
    }

    @Test
    void testEditByNameGcpEncryptionResourcesThrowsErrorWhenKeyValidationFails() {
        ParametersDto parameters = ParametersDto.builder()
                .withAccountId(ACCOUNT_ID)
                .withGcpParametersDto(GcpParametersDto.builder()
                        .withGcpResourceEncryptionParametersDto(GcpResourceEncryptionParametersDto.builder()
                                .withEncryptionKey("dummyEncryptionKey")
                                .build())
                        .build())
                .build();
        EnvironmentEditDto environmentDto = EnvironmentEditDto.builder()
                .withAccountId(ACCOUNT_ID)
                .withParameters(parameters)
                .build();
        Environment environment = new Environment();
        environment.setAccountId(ACCOUNT_ID);
        BaseParameters baseParameters = new GcpParameters();
        baseParameters.setId(123L);
        ValidationResult validationResultError = ValidationResult.builder().error("Wrong key format").build();
        when(environmentService.getValidatorService()).thenReturn(validatorService);
        when(validatorService.validateEncryptionKey("dummyEncryptionKey")).thenReturn(validationResultError);
        when(parametersService.findByEnvironment(any())).thenReturn(Optional.of(baseParameters));
        assertThrows(BadRequestException.class, () -> environmentModificationServiceUnderTest.edit(environmentMock(), environmentDto));

        verify(parametersService, never()).saveParameters(environment, parameters);
    }

    @Test
    void testEditByNameGcpEncryptionResourcesWhenKeyValidationPass() {
        ParametersDto parameters = ParametersDto.builder()
                .withAccountId(ACCOUNT_ID)
                .withGcpParametersDto(GcpParametersDto.builder()
                        .withGcpResourceEncryptionParametersDto(GcpResourceEncryptionParametersDto.builder()
                                .withEncryptionKey("dummyEncryptionKey")
                                .build())
                        .build())
                .build();
        EnvironmentEditDto environmentDto = EnvironmentEditDto.builder()
                .withAccountId(ACCOUNT_ID)
                .withParameters(parameters)
                .build();
        Environment environment = new Environment();
        environment.setAccountId(ACCOUNT_ID);
        GcpParameters gcpParameters = new GcpParameters();
        gcpParameters.setEncryptionKey("dummyEncryptionKey");
        BaseParameters baseParameters = gcpParameters;
        baseParameters.setId(123L);
        when(environmentService.getValidatorService()).thenReturn(validatorService);
        when(validatorService.validateEncryptionKey("dummyEncryptionKey")).thenReturn(ValidationResult.builder().build());
        when(parametersService.findByEnvironment(any())).thenReturn(Optional.of(baseParameters));
        when(parametersService.saveParameters(environment, parameters)).thenReturn(baseParameters);

        environmentModificationServiceUnderTest.edit(environment, environmentDto);

        ArgumentCaptor<Environment> environmentArgumentCaptor = ArgumentCaptor.forClass(Environment.class);
        verify(environmentService).save(environmentArgumentCaptor.capture());
        assertEquals("dummyEncryptionKey", ((GcpParameters) environmentArgumentCaptor.getValue().getParameters()).getEncryptionKey());
    }

    @Test
    void changeCredentialByEnvironmentName() {
        String credentialName = "credentialName";
        Credential value = new Credential();
        EnvironmentChangeCredentialDto environmentChangeDto = EnvironmentChangeCredentialDto.builder()
                .withCredentialName(credentialName)
                .build();
        when(environmentService
                .findByNameAndAccountIdAndArchivedIsFalse(eq(ENVIRONMENT_NAME), eq(ACCOUNT_ID))).thenReturn(Optional.of(new Environment()));
        when(credentialService.getByNameForAccountId(eq(credentialName), eq(ACCOUNT_ID), eq(ENVIRONMENT))).thenReturn(value);

        environmentModificationServiceUnderTest.changeCredentialByEnvironmentName(ACCOUNT_ID, ENVIRONMENT_NAME, environmentChangeDto);

        ArgumentCaptor<Environment> environmentArgumentCaptor = ArgumentCaptor.forClass(Environment.class);
        verify(environmentService).save(environmentArgumentCaptor.capture());
        assertEquals(value, environmentArgumentCaptor.getValue().getCredential());
    }

    @Test
    void changeCredentialByEnvironmentCrn() {
        String credentialName = "credentialName";
        Credential value = new Credential();
        EnvironmentChangeCredentialDto environmentChangeDto = EnvironmentChangeCredentialDto.builder()
                .withCredentialName(credentialName)
                .build();
        when(environmentService
                .findByResourceCrnAndAccountIdAndArchivedIsFalse(eq(CRN), eq(ACCOUNT_ID))).thenReturn(Optional.of(new Environment()));
        when(credentialService.getByNameForAccountId(eq(credentialName), eq(ACCOUNT_ID), eq(ENVIRONMENT))).thenReturn(value);

        environmentModificationServiceUnderTest.changeCredentialByEnvironmentCrn(ACCOUNT_ID, CRN, environmentChangeDto);

        ArgumentCaptor<Environment> environmentArgumentCaptor = ArgumentCaptor.forClass(Environment.class);
        verify(environmentService).save(environmentArgumentCaptor.capture());
        assertEquals(value, environmentArgumentCaptor.getValue().getCredential());
    }

    @Test
    void testEditAuthenticationIfChangedWhenHasValidationError() {
        AuthenticationDto authenticationDto = AuthenticationDto.builder().build();
        EnvironmentEditDto environmentEditDto = EnvironmentEditDto.builder().withAuthentication(authenticationDto).build();
        Environment environment = new Environment();

        ValidationResult validationResult = ValidationResult.builder().error("Error").build();

        when(environmentResourceService.isExistingSshKeyUpdateSupported(environment)).thenReturn(true);
        when(environmentResourceService.isRawSshKeyUpdateSupported(environment)).thenReturn(false);
        when(environmentService.getValidatorService()).thenReturn(validatorService);
        when(validatorService.validateAuthenticationModification(environmentEditDto, environment)).thenReturn(validationResult);

        BadRequestException badRequestException = assertThrows(BadRequestException.class,
                () -> environmentModificationServiceUnderTest.editAuthenticationIfChanged(environmentEditDto, environment));

        assertEquals(badRequestException.getMessage(), "Error");
    }

    @Test
    void testEditAuthenticationIfChangedWhenNeedToCreateSshKey() {
        AuthenticationDto authenticationDto = AuthenticationDto.builder()
                .withPublicKey("ssh-key")
                .build();
        EnvironmentEditDto environmentEditDto = EnvironmentEditDto.builder().withAuthentication(authenticationDto).build();
        Environment environment = new Environment();
        EnvironmentAuthentication originalEnvironmentAuthentication = new EnvironmentAuthentication();
        originalEnvironmentAuthentication.setPublicKey("original-ssh-key");
        originalEnvironmentAuthentication.setManagedKey(false);
        environment.setAuthentication(originalEnvironmentAuthentication);

        EnvironmentAuthentication newEnvironmentAuthentication = new EnvironmentAuthentication();
        newEnvironmentAuthentication.setPublicKey("new-ssh-key");

        when(environmentService.getValidatorService()).thenReturn(validatorService);
        when(validatorService.validateAuthenticationModification(environmentEditDto, environment)).thenReturn(validationResult);
        when(authenticationDtoConverter.dtoToAuthentication(authenticationDto)).thenReturn(newEnvironmentAuthentication);
        when(environmentResourceService.isExistingSshKeyUpdateSupported(environment)).thenReturn(true);
        when(environmentResourceService.isRawSshKeyUpdateSupported(environment)).thenReturn(false);
        when(environmentResourceService.createAndUpdateSshKey(environment)).thenReturn(true);

        environmentModificationServiceUnderTest.editAuthenticationIfChanged(environmentEditDto, environment);

        verify(environmentResourceService, times(1)).createAndUpdateSshKey(environment);
        verify(environmentResourceService, times(0)).deletePublicKey(environment, "old-public-key-id");
        assertEquals(environment.getAuthentication().getPublicKey(), "new-ssh-key");
    }

    @Test
    void testEditAuthenticationIfChangedWhenNeedToCreateSshKeyAndDeleteOldOne() {
        AuthenticationDto authenticationDto = AuthenticationDto.builder()
                .withPublicKey("ssh-key")
                .build();
        EnvironmentEditDto environmentEditDto = EnvironmentEditDto.builder().withAuthentication(authenticationDto).build();
        Environment environment = new Environment();
        EnvironmentAuthentication originalEnvironmentAuthentication = new EnvironmentAuthentication();
        originalEnvironmentAuthentication.setPublicKey("original-ssh-key");
        originalEnvironmentAuthentication.setManagedKey(true);
        originalEnvironmentAuthentication.setPublicKeyId("old-public-key-id");

        environment.setAuthentication(originalEnvironmentAuthentication);

        EnvironmentAuthentication newEnvironmentAuthentication = new EnvironmentAuthentication();
        newEnvironmentAuthentication.setPublicKey("new-ssh-key");

        when(environmentService.getValidatorService()).thenReturn(validatorService);
        when(validatorService.validateAuthenticationModification(environmentEditDto, environment)).thenReturn(validationResult);
        when(authenticationDtoConverter.dtoToAuthentication(authenticationDto)).thenReturn(newEnvironmentAuthentication);
        when(environmentResourceService.isExistingSshKeyUpdateSupported(environment)).thenReturn(true);
        when(environmentResourceService.isRawSshKeyUpdateSupported(environment)).thenReturn(false);
        when(environmentResourceService.createAndUpdateSshKey(environment)).thenReturn(true);

        EnvironmentDto environmentDto = EnvironmentDto.builder().build();
        when(environmentDtoConverter.environmentToDto(environment)).thenReturn(environmentDto);

        ThreadBasedUserCrnProvider.doAs(CRN, () -> environmentModificationServiceUnderTest.editAuthenticationIfChanged(environmentEditDto, environment));

        verify(environmentResourceService, times(1)).createAndUpdateSshKey(environment);
        verify(environmentResourceService, never()).deletePublicKey(any(Environment.class), anyString());
        verify(eventSenderService).sendEventAndNotification(environmentDto, CRN, ResourceEvent.ENVIRONMENT_SSH_DELETION_SKIPPED,
                List.of("old-public-key-id"));
        assertEquals(environment.getAuthentication().getPublicKey(), "new-ssh-key");
    }

    @Test
    void testEditAuthenticationIfChangedWhenNeedToDeleteOldKey() {
        AuthenticationDto authenticationDto = AuthenticationDto.builder().build();
        EnvironmentEditDto environmentEditDto = EnvironmentEditDto.builder().withAuthentication(authenticationDto).build();

        Environment environment = new Environment();
        EnvironmentAuthentication originalEnvironmentAuthentication = new EnvironmentAuthentication();
        originalEnvironmentAuthentication.setManagedKey(true);
        originalEnvironmentAuthentication.setPublicKeyId("old-public-key-id");
        environment.setAuthentication(originalEnvironmentAuthentication);

        EnvironmentAuthentication newEnvironmentAuthentication = new EnvironmentAuthentication();

        when(environmentService.getValidatorService()).thenReturn(validatorService);
        when(environmentResourceService.isExistingSshKeyUpdateSupported(environment)).thenReturn(true);
        when(environmentResourceService.isRawSshKeyUpdateSupported(environment)).thenReturn(false);
        when(validatorService.validateAuthenticationModification(environmentEditDto, environment)).thenReturn(validationResult);
        when(authenticationDtoConverter.dtoToAuthentication(authenticationDto)).thenReturn(newEnvironmentAuthentication);

        EnvironmentDto environmentDto = EnvironmentDto.builder().build();
        when(environmentDtoConverter.environmentToDto(environment)).thenReturn(environmentDto);

        ThreadBasedUserCrnProvider.doAs(CRN, () -> environmentModificationServiceUnderTest.editAuthenticationIfChanged(environmentEditDto, environment));

        verify(environmentResourceService, never()).deletePublicKey(any(Environment.class), anyString());
        verify(eventSenderService).sendEventAndNotification(environmentDto, CRN, ResourceEvent.ENVIRONMENT_SSH_DELETION_SKIPPED,
                List.of("old-public-key-id"));
        verify(environmentResourceService, times(0)).createAndUpdateSshKey(environment);
    }

    @Test
    void testEditAuthenticationIfChangedWhenDontDeleteOldKey() {
        AuthenticationDto authenticationDto = AuthenticationDto.builder().build();
        EnvironmentEditDto environmentEditDto = EnvironmentEditDto.builder().withAuthentication(authenticationDto).build();

        Environment environment = new Environment();
        EnvironmentAuthentication originalEnvironmentAuthentication = new EnvironmentAuthentication();
        originalEnvironmentAuthentication.setManagedKey(false);
        originalEnvironmentAuthentication.setPublicKeyId("old-public-key-id");
        environment.setAuthentication(originalEnvironmentAuthentication);

        EnvironmentAuthentication newEnvironmentAuthentication = new EnvironmentAuthentication();

        when(environmentService.getValidatorService()).thenReturn(validatorService);
        when(validatorService.validateAuthenticationModification(environmentEditDto, environment)).thenReturn(validationResult);
        when(environmentResourceService.isExistingSshKeyUpdateSupported(environment)).thenReturn(true);
        when(environmentResourceService.isRawSshKeyUpdateSupported(environment)).thenReturn(false);
        when(authenticationDtoConverter.dtoToAuthentication(authenticationDto)).thenReturn(newEnvironmentAuthentication);

        environmentModificationServiceUnderTest.editAuthenticationIfChanged(environmentEditDto, environment);

        verify(environmentResourceService, times(0)).deletePublicKey(environment, "old-public-key-id");
        verify(environmentResourceService, times(0)).createAndUpdateSshKey(environment);
    }

    @Test
    void testEditAuthenticationIfChangedWhenNotCreatedAndRevertToOldOne() {
        AuthenticationDto authenticationDto = AuthenticationDto.builder()
                .withPublicKey("ssh-key")
                .build();
        EnvironmentEditDto environmentEditDto = EnvironmentEditDto.builder().withAuthentication(authenticationDto).build();
        Environment environment = new Environment();
        EnvironmentAuthentication originalEnvironmentAuthentication = new EnvironmentAuthentication();
        originalEnvironmentAuthentication.setPublicKey("original-ssh-key");
        originalEnvironmentAuthentication.setManagedKey(false);
        environment.setAuthentication(originalEnvironmentAuthentication);

        EnvironmentAuthentication newEnvironmentAuthentication = new EnvironmentAuthentication();
        newEnvironmentAuthentication.setPublicKey("new-ssh-key");

        when(environmentService.getValidatorService()).thenReturn(validatorService);
        when(validatorService.validateAuthenticationModification(environmentEditDto, environment)).thenReturn(validationResult);
        when(authenticationDtoConverter.dtoToAuthentication(authenticationDto)).thenReturn(newEnvironmentAuthentication);
        when(environmentResourceService.isExistingSshKeyUpdateSupported(environment)).thenReturn(true);
        when(environmentResourceService.isRawSshKeyUpdateSupported(environment)).thenReturn(false);
        when(environmentResourceService.createAndUpdateSshKey(environment)).thenReturn(false);

        environmentModificationServiceUnderTest.editAuthenticationIfChanged(environmentEditDto, environment);

        verify(environmentResourceService, times(1)).createAndUpdateSshKey(environment);
        verify(environmentResourceService, times(0)).deletePublicKey(environment, "old-public-key-id");
        assertEquals(environment.getAuthentication().getPublicKey(), "original-ssh-key");
    }

    @Test
    void testEditAuthenticationIfChangedWhenNeedToSshKeyUpdateSupportedAndNewSshKeyApplied() {
        AuthenticationDto authenticationDto = AuthenticationDto.builder()
                .withPublicKey("ssh-key")
                .build();
        EnvironmentEditDto environmentEditDto = EnvironmentEditDto.builder().withAuthentication(authenticationDto).build();
        Environment environment = new Environment();
        EnvironmentAuthentication originalEnvironmentAuthentication = new EnvironmentAuthentication();
        originalEnvironmentAuthentication.setPublicKey("original-ssh-key");
        originalEnvironmentAuthentication.setManagedKey(false);
        environment.setAuthentication(originalEnvironmentAuthentication);

        EnvironmentAuthentication newEnvironmentAuthentication = new EnvironmentAuthentication();
        newEnvironmentAuthentication.setPublicKey("new-ssh-key");

        when(environmentService.getValidatorService()).thenReturn(validatorService);
        when(validatorService.validateAuthenticationModification(environmentEditDto, environment)).thenReturn(validationResult);
        when(authenticationDtoConverter.dtoToAuthentication(authenticationDto)).thenReturn(newEnvironmentAuthentication);
        when(environmentResourceService.isExistingSshKeyUpdateSupported(environment)).thenReturn(false);
        when(environmentResourceService.isRawSshKeyUpdateSupported(environment)).thenReturn(true);
        when(authenticationDtoConverter.dtoToSshUpdatedAuthentication(authenticationDto)).thenReturn(newEnvironmentAuthentication);

        environmentModificationServiceUnderTest.editAuthenticationIfChanged(environmentEditDto, environment);

        assertEquals(environment.getAuthentication().getPublicKey(), "new-ssh-key");
    }

    @Test
    public void testChangeTelemetryFeaturesByEnvironmentName() {
        String accountId = "myAccountId";
        String envName = "myEnvName";
        EnvironmentFeatures featuresInput = new EnvironmentFeatures();
        Environment environment = new Environment();
        environment.setTelemetry(new EnvironmentTelemetry());
        when(environmentService.findByNameAndAccountIdAndArchivedIsFalse(envName, accountId))
                .thenReturn(Optional.of(environment));
        when(environmentService.save(environment)).thenReturn(environment);
        when(environmentDtoConverter.environmentToDto(environment)).thenReturn(new EnvironmentDto());

        environmentModificationServiceUnderTest.changeTelemetryFeaturesByEnvironmentName(accountId, envName, featuresInput);

        verify(environmentService).save(any());
    }

    @Test
    public void testChangeTelemetryFeaturesByEnvironmentCrn() {
        String accountId = "myAccountId";
        String envCrn = "myEnvCrn";
        EnvironmentFeatures featuresInput = new EnvironmentFeatures();
        featuresInput.addCloudStorageLogging(false);
        Environment environment = new Environment();
        environment.setTelemetry(new EnvironmentTelemetry());
        when(environmentService.findByResourceCrnAndAccountIdAndArchivedIsFalse(envCrn, accountId))
                .thenReturn(Optional.of(environment));
        when(environmentService.save(environment)).thenReturn(environment);
        when(environmentDtoConverter.environmentToDto(environment)).thenReturn(new EnvironmentDto());

        environmentModificationServiceUnderTest.changeTelemetryFeaturesByEnvironmentCrn(accountId, envCrn, featuresInput);

        verify(environmentService).save(any());
        assertFalse(environment.getTelemetry().getFeatures().getCloudStorageLogging().getEnabled());
    }

    @Test
    void testUpdateAzureResourceEncryptionParametersByEnvironmentName() {
        UpdateAzureResourceEncryptionDto updateAzureResourceEncryptionDto = UpdateAzureResourceEncryptionDto.builder()
                .withAzureResourceEncryptionParametersDto(AzureResourceEncryptionParametersDto.builder()
                        .withEncryptionKeyUrl("dummyKeyUrl")
                        .withEncryptionKeyResourceGroupName("dummyResourceGroupName")
                        .build())
                .build();
        CreatedDiskEncryptionSet createdDiskEncryptionSet = new CreatedDiskEncryptionSet.Builder()
                .withDiskEncryptionSetId("dummyId")
                .build();
        Environment env = new Environment();
        env.setParameters(new AzureParameters());
        when(environmentService.getValidatorService()).thenReturn(validatorService);
        when(environmentService
                .findByNameAndAccountIdAndArchivedIsFalse(eq(ENVIRONMENT_NAME), eq(ACCOUNT_ID))).thenReturn(Optional.of(env));
        when(validatorService.validateEncryptionKeyUrl(any(String.class))).thenReturn(ValidationResult.builder().build());
        when(environmentDtoConverter.environmentToDto(env)).thenReturn(new EnvironmentDto());
        when(environmentEncryptionService.createEncryptionResources(any(EnvironmentDto.class))).thenReturn(createdDiskEncryptionSet);

        environmentModificationServiceUnderTest.updateAzureResourceEncryptionParametersByEnvironmentName(ACCOUNT_ID,
                ENVIRONMENT_NAME, updateAzureResourceEncryptionDto);

        ArgumentCaptor<AzureParameters> azureParametersArgumentCaptor = ArgumentCaptor.forClass(AzureParameters.class);
        verify(azureParametersRepository).save(azureParametersArgumentCaptor.capture());
        assertEquals("dummyKeyUrl", azureParametersArgumentCaptor.getValue().getEncryptionKeyUrl());
        assertEquals("dummyResourceGroupName", azureParametersArgumentCaptor.getValue().getEncryptionKeyResourceGroupName());
    }

    @Test
    void testUpdateAzureResourceEncryptionParametersByEnvironmentCrn() {
        UpdateAzureResourceEncryptionDto updateAzureResourceEncryptionDto = UpdateAzureResourceEncryptionDto.builder()
                .withAzureResourceEncryptionParametersDto(AzureResourceEncryptionParametersDto.builder()
                        .withEncryptionKeyUrl("dummyKeyUrl")
                        .withEncryptionKeyResourceGroupName("dummyResourceGroupName")
                        .withUserManagedIdentity("managedidentity")
                        .build())
                .build();
        CreatedDiskEncryptionSet createdDiskEncryptionSet = new CreatedDiskEncryptionSet.Builder()
                .withDiskEncryptionSetId("dummyId")
                .build();
        Environment env = new Environment();
        env.setParameters(new AzureParameters());
        when(environmentService.getValidatorService()).thenReturn(validatorService);
        when(environmentService
                .findByResourceCrnAndAccountIdAndArchivedIsFalse(eq(ENVIRONMENT_NAME), eq(ACCOUNT_ID))).thenReturn(Optional.of(env));
        when(validatorService.validateEncryptionKeyUrl(any(String.class))).thenReturn(ValidationResult.builder().build());
        when(environmentDtoConverter.environmentToDto(env)).thenReturn(new EnvironmentDto());
        when(environmentEncryptionService.createEncryptionResources(any(EnvironmentDto.class))).thenReturn(createdDiskEncryptionSet);

        environmentModificationServiceUnderTest.updateAzureResourceEncryptionParametersByEnvironmentCrn(ACCOUNT_ID,
                ENVIRONMENT_NAME, updateAzureResourceEncryptionDto);

        ArgumentCaptor<AzureParameters> azureParametersArgumentCaptor = ArgumentCaptor.forClass(AzureParameters.class);
        verify(azureParametersRepository).save(azureParametersArgumentCaptor.capture());
        assertEquals("dummyKeyUrl", azureParametersArgumentCaptor.getValue().getEncryptionKeyUrl());
        assertEquals("dummyResourceGroupName", azureParametersArgumentCaptor.getValue().getEncryptionKeyResourceGroupName());
    }

    @Test
    void testUpdateAzureResourceEncryptionParametersErrorsWhenEncryptionKeyAlreadyPresent() {
        UpdateAzureResourceEncryptionDto updateAzureResourceEncryptionDto = UpdateAzureResourceEncryptionDto.builder()
                .withAzureResourceEncryptionParametersDto(AzureResourceEncryptionParametersDto.builder()
                        .withEncryptionKeyUrl("dummyKeyUrl")
                        .withEncryptionKeyResourceGroupName("dummyResourceGroupName")
                        .build())
                .build();
        Environment env = new Environment();
        AzureParameters azureParameters = new AzureParameters();
        azureParameters.setEncryptionKeyUrl("dummyEncryptionKey");
        env.setParameters(azureParameters);

        when(environmentService
                .findByResourceCrnAndAccountIdAndArchivedIsFalse(eq(ENVIRONMENT_NAME), eq(ACCOUNT_ID))).thenReturn(Optional.of(env));

        BadRequestException badRequestException = assertThrows(BadRequestException.class,
                () -> environmentModificationServiceUnderTest.updateAzureResourceEncryptionParametersByEnvironmentCrn(ACCOUNT_ID,
                        ENVIRONMENT_NAME, updateAzureResourceEncryptionDto));

        assertEquals(badRequestException.getMessage(), String.format("Encryption Key '%s' is already set for the environment '%s'. " +
                "Modifying the encryption key is not allowed.", "dummyEncryptionKey", ENVIRONMENT_NAME));
    }

    @Test
    void testUpdateAzureResourceEncryptionParametersNoErrorWhenSameEncryptionKeyAlreadyPresent() {
        UpdateAzureResourceEncryptionDto updateAzureResourceEncryptionDto = UpdateAzureResourceEncryptionDto.builder()
                .withAzureResourceEncryptionParametersDto(AzureResourceEncryptionParametersDto.builder()
                        .withEncryptionKeyUrl("dummyKeyUrl")
                        .withEncryptionKeyResourceGroupName("dummyResourceGroupName")
                        .build())
                .build();
        Environment env = new Environment();
        AzureParameters azureParameters = new AzureParameters();
        azureParameters.setEncryptionKeyUrl("dummyKeyUrl");
        env.setParameters(azureParameters);
        when(environmentService.getValidatorService()).thenReturn(validatorService);
        when(environmentService
                .findByResourceCrnAndAccountIdAndArchivedIsFalse(eq(ENVIRONMENT_NAME), eq(ACCOUNT_ID))).thenReturn(Optional.of(env));
        when(validatorService.validateEncryptionKeyUrl(any(String.class))).thenReturn(ValidationResult.builder().build());
        when(environmentDtoConverter.environmentToDto(env)).thenReturn(new EnvironmentDto());

        environmentModificationServiceUnderTest.updateAzureResourceEncryptionParametersByEnvironmentCrn(ACCOUNT_ID,
                ENVIRONMENT_NAME, updateAzureResourceEncryptionDto);
        verify(environmentDtoConverter, times(1)).environmentToDto(env);
    }

    @Test
    void editByNameSubnetIdChange() {
        BaseNetwork awsNetwork = new AwsNetwork();
        DescribeFreeIpaResponse describeFreeIpaResponse = new DescribeFreeIpaResponse();

        EnvironmentEditDto environmentDto = EnvironmentEditDto.builder()
                .withAccountId(ACCOUNT_ID)
                .withNetwork(
                        NetworkDto.builder()
                                .withNetworkId("abs-123")
                                .withSubnetMetas(Map.of("subnet-1", new CloudSubnet()))
                                .build())
                .build();
        Environment environment = new Environment();
        when(networkService.validate(any(), any(), any()))
                .thenReturn(awsNetwork);
        when(freeIpaService.describe(any()))
                .thenReturn(Optional.of(describeFreeIpaResponse));
        when(networkService.refreshMetadataFromCloudProvider(any(), any(), any()))
                .thenReturn(awsNetwork);
        when(networkService.refreshProviderSpecificParameters(any(), any(), any()))
                .thenReturn(awsNetwork);
        when(networkService.refreshServiceEndpointCreation(any(), any(), any()))
                .thenReturn(awsNetwork);
        when(dnsV1Endpoint.addDnsZoneForSubnetIds(any())).thenReturn(new AddDnsZoneForSubnetsResponse());
        when(environmentService.save(any()))
                .thenReturn(environment);
        when(environmentDtoConverter.environmentToDto(environment))
                .thenReturn(new EnvironmentDto());
        when(environmentDtoConverter.networkToNetworkDto(any()))
                .thenReturn(NetworkDto.builder().withNetworkId("abs-123").build());

        environmentModificationServiceUnderTest.edit(environment, environmentDto);

        verify(networkService, times(1)).validate(any(), any(), any());
        verify(freeIpaService, times(1)).describe(any());
        verify(networkService, times(1)).refreshMetadataFromCloudProvider(any(), any(), any());
        verify(networkService, times(1)).refreshProviderSpecificParameters(any(), any(), any());
        verify(networkService, times(1)).refreshServiceEndpointCreation(any(), any(), any());
        verify(dnsV1Endpoint, times(1)).addDnsZoneForSubnetIds(any());
        verify(environmentService, times(1)).save(any());
        verify(environmentDtoConverter, times(1)).environmentToDto(any());
        verify(environmentDtoConverter, times(1)).networkToNetworkDto(any());
        assertEquals(environment.getNetwork(), awsNetwork);
    }

    @Test
    void editByNameNetworkCidrsChange() {
        Environment environment = new Environment();
        AwsNetwork awsNetwork = new AwsNetwork();
        awsNetwork.setNetworkCidrs("10.84.128.0/17");
        environment.setNetwork(awsNetwork);
        environment.setCloudPlatform("AWS");

        String networkCidrsString = "10.84.128.0/17,10.84.0.0/17";

        AwsNetwork updatedAwsNetwork = new AwsNetwork();
        updatedAwsNetwork.setNetworkCidrs(networkCidrsString);

        Set<String> networkCidrsSet = Set.of("10.84.128.0/17", "10.84.0.0/17");
        List<String> networkCidrsList = List.of("10.84.128.0/17", "10.84.0.0/17");
        NetworkDto network = NetworkDto.builder()
                .withNetworkCidrs(networkCidrsSet)
                .build();
        EnvironmentEditDto environmentDto = EnvironmentEditDto.builder()
                .withAccountId(ACCOUNT_ID)
                .withNetwork(network)
                .build();

        when(networkService.validate(awsNetwork, environmentDto, environment)).thenReturn(awsNetwork);
        when(networkService.refreshMetadataFromCloudProvider(awsNetwork, environmentDto, environment)).thenReturn(updatedAwsNetwork);
        when(networkService.refreshProviderSpecificParameters(updatedAwsNetwork, environmentDto, environment)).thenReturn(updatedAwsNetwork);
        when(networkService.refreshServiceEndpointCreation(updatedAwsNetwork, environmentDto, environment)).thenReturn(updatedAwsNetwork);
        when(networkService.findByEnvironment(any())).thenReturn(Optional.empty());
        when(networkService.saveNetwork(any(), any(), anyString(), any(), any())).thenReturn(new AwsNetwork());

        ThreadBasedUserCrnProvider.doAs(CRN, () -> environmentModificationServiceUnderTest.edit(environment, environmentDto));

        ArgumentCaptor<Environment> environmentArgumentCaptor = ArgumentCaptor.forClass(Environment.class);
        verify(environmentService).save(environmentArgumentCaptor.capture());

        List<String> savedNetworkCidrs = Arrays.stream(environmentArgumentCaptor.getValue().getNetwork().getNetworkCidrs().split(","))
                .map(String::trim)
                .sorted()
                .toList();
        List<String> expectedNetworkCidrs = Arrays.stream(networkCidrsString.split(","))
                .map(String::trim)
                .sorted()
                .toList();
        assertEquals(expectedNetworkCidrs, savedNetworkCidrs);
        verify(environmentReactorFlowManager).triggerNetworkCidrsModification(environment, networkCidrsList);
    }

    @Test
    void editByNameRefreshNetworkWithoutNetworkDtoTriggersCidrsModification() {
        Environment environment = new Environment();
        AwsNetwork awsNetwork = new AwsNetwork();
        awsNetwork.setNetworkCidrs("10.84.128.0/17");
        environment.setNetwork(awsNetwork);
        environment.setCloudPlatform("AWS");

        String networkCidrsString = "10.84.128.0/17,10.84.0.0/17";
        AwsNetwork updatedAwsNetwork = new AwsNetwork();
        updatedAwsNetwork.setNetworkCidrs(networkCidrsString);
        List<String> networkCidrsList = List.of("10.84.128.0/17", "10.84.0.0/17");

        EnvironmentEditDto environmentDto = EnvironmentEditDto.builder()
                .withAccountId(ACCOUNT_ID)
                .withRefreshNetwork(true)
                .build();

        when(networkService.refreshMetadataFromCloudProvider(awsNetwork, environmentDto, environment)).thenReturn(updatedAwsNetwork);
        when(networkService.refreshServiceEndpointCreation(updatedAwsNetwork, environmentDto, environment)).thenReturn(updatedAwsNetwork);
        when(networkService.findByEnvironment(any())).thenReturn(Optional.empty());
        when(networkService.saveNetwork(any(), any(), anyString(), any(), any())).thenReturn(new AwsNetwork());

        ThreadBasedUserCrnProvider.doAs(CRN, () -> environmentModificationServiceUnderTest.edit(environment, environmentDto));

        verify(networkService, never()).validate(any(), any(), any());
        verify(networkService, never()).refreshProviderSpecificParameters(any(), any(), any());
        verify(networkService, times(1)).refreshMetadataFromCloudProvider(awsNetwork, environmentDto, environment);
        verify(networkService, times(1)).refreshServiceEndpointCreation(updatedAwsNetwork, environmentDto, environment);
        verify(environmentReactorFlowManager).triggerNetworkCidrsModification(environment, networkCidrsList);
    }

    @Test
    void editByNameRefreshNetworkWithNetworkDtoCallsAllRefreshMethods() {
        Environment environment = new Environment();
        AwsNetwork awsNetwork = new AwsNetwork();
        awsNetwork.setNetworkCidrs("10.84.128.0/17");
        environment.setNetwork(awsNetwork);
        environment.setCloudPlatform("AWS");

        String networkCidrsString = "10.84.128.0/17,10.84.0.0/17";
        AwsNetwork updatedAwsNetwork = new AwsNetwork();
        updatedAwsNetwork.setNetworkCidrs(networkCidrsString);
        List<String> networkCidrsList = List.of("10.84.128.0/17", "10.84.0.0/17");

        NetworkDto network = NetworkDto.builder().build();
        EnvironmentEditDto environmentDto = EnvironmentEditDto.builder()
                .withAccountId(ACCOUNT_ID)
                .withNetwork(network)
                .withRefreshNetwork(true)
                .build();

        when(networkService.validate(awsNetwork, environmentDto, environment)).thenReturn(awsNetwork);
        when(networkService.refreshMetadataFromCloudProvider(awsNetwork, environmentDto, environment)).thenReturn(updatedAwsNetwork);
        when(networkService.refreshProviderSpecificParameters(updatedAwsNetwork, environmentDto, environment)).thenReturn(updatedAwsNetwork);
        when(networkService.refreshServiceEndpointCreation(updatedAwsNetwork, environmentDto, environment)).thenReturn(updatedAwsNetwork);
        when(networkService.findByEnvironment(any())).thenReturn(Optional.empty());
        when(networkService.saveNetwork(any(), any(), anyString(), any(), any())).thenReturn(new AwsNetwork());

        ThreadBasedUserCrnProvider.doAs(CRN, () -> environmentModificationServiceUnderTest.edit(environment, environmentDto));

        verify(networkService, times(1)).validate(awsNetwork, environmentDto, environment);
        verify(networkService, times(1)).refreshMetadataFromCloudProvider(awsNetwork, environmentDto, environment);
        verify(networkService, times(1)).refreshProviderSpecificParameters(updatedAwsNetwork, environmentDto, environment);
        verify(networkService, times(1)).refreshServiceEndpointCreation(updatedAwsNetwork, environmentDto, environment);
        verify(environmentReactorFlowManager).triggerNetworkCidrsModification(environment, networkCidrsList);
    }

    @Test
    void editByNameRefreshNetworkFalseWithoutNetworkDtoDoesNothing() {
        Environment environment = new Environment();
        AwsNetwork awsNetwork = new AwsNetwork();
        awsNetwork.setNetworkCidrs("10.84.128.0/17");
        environment.setNetwork(awsNetwork);
        environment.setCloudPlatform("AWS");

        EnvironmentEditDto environmentDto = EnvironmentEditDto.builder()
                .withAccountId(ACCOUNT_ID)
                .withRefreshNetwork(false)
                .build();

        ThreadBasedUserCrnProvider.doAs(CRN, () -> environmentModificationServiceUnderTest.edit(environment, environmentDto));

        verify(networkService, never()).validate(any(), any(), any());
        verify(networkService, never()).refreshMetadataFromCloudProvider(any(), any(), any());
        verify(networkService, never()).refreshProviderSpecificParameters(any(), any(), any());
        verify(networkService, never()).refreshServiceEndpointCreation(any(), any(), any());
        verify(environmentReactorFlowManager, never()).triggerNetworkCidrsModification(any(), any());
    }

    @Test
    void editProxyConfig() {
        ProxyConfig newProxyConfig = new ProxyConfig();
        newProxyConfig.setName("proxy-name");
        EnvironmentEditDto environmentEditDto = EnvironmentEditDto.builder()
                .withAccountId(ACCOUNT_ID)
                .withProxyConfig(newProxyConfig)
                .build();

        Environment environment = new Environment();
        ProxyConfig oldProxyConfig = new ProxyConfig();
        oldProxyConfig.setName("old-proxy-name");
        environment.setProxyConfig(oldProxyConfig);
        when(environmentService.save(environment)).thenReturn(environment);
        EnvironmentDto environmentDto = new EnvironmentDto();
        when(environmentDtoConverter.environmentToDto(environment))
                .thenReturn(environmentDto);
        when(proxyConfigService.getByNameForAccountId(eq(newProxyConfig.getName()), eq(ACCOUNT_ID))).thenReturn(newProxyConfig);
        when(proxyConfigModificationService.shouldModify(environment, newProxyConfig)).thenReturn(true);

        environmentModificationServiceUnderTest.edit(environment, environmentEditDto);

        verify(environmentService, times(1)).save(any());
        verify(proxyConfigModificationService, times(1)).shouldModify(environment, newProxyConfig);
        verify(proxyConfigModificationService, times(1)).validateModify(environmentDto);
        verify(environmentReactorFlowManager, times(1)).triggerEnvironmentProxyConfigModification(environmentDto, newProxyConfig);
    }

    @Test
    void editDataServices() {
        String newIdentity = "newIdentity";
        AzureDataServiceParameters azureDataServiceParams = AzureDataServiceParameters.builder()
                .withSharedManagedIdentity(newIdentity)
                .build();
        EnvironmentDataServices dataServices = EnvironmentDataServices.builder().withAzure(azureDataServiceParams).build();
        EnvironmentEditDto environmentDto = EnvironmentEditDto.builder()
                .withAccountId(ACCOUNT_ID)
                .withDataServices(dataServices)
                .build();
        Environment environment = new Environment();
        environment.setAccountId(ACCOUNT_ID);
        when(environmentDtoConverter.environmentToDto(environment)).thenReturn(EnvironmentDto.builder().build());
        when(environmentFlowValidatorService.validateEnvironmentDataServices(any())).thenReturn(ValidationResult.builder().build());

        environmentModificationServiceUnderTest.edit(environment, environmentDto);

        ArgumentCaptor<Environment> savedCaptor = ArgumentCaptor.forClass(Environment.class);
        verify(environmentService).save(savedCaptor.capture());
        Environment saved = savedCaptor.getValue();
        assertThat(saved.getDataServices()).isNotNull();
        assertThat(saved.getDataServices().azure()).isNotNull();
        assertThat(saved.getDataServices().azure().sharedManagedIdentity()).isEqualTo(newIdentity);
    }

    @Test
    void editDataServicesShouldThrowBadRequestExceptionWhenDataServicesIsNotValid() {
        String newIdentity = "newIdentity";
        AzureDataServiceParameters azureDataServiceParams = AzureDataServiceParameters.builder()
                .withSharedManagedIdentity(newIdentity)
                .build();
        EnvironmentDataServices dataServices = EnvironmentDataServices.builder().withAzure(azureDataServiceParams).build();
        EnvironmentEditDto environmentDto = EnvironmentEditDto.builder()
                .withAccountId(ACCOUNT_ID)
                .withDataServices(dataServices)
                .build();
        Environment environment = new Environment();
        environment.setAccountId(ACCOUNT_ID);
        when(environmentDtoConverter.environmentToDto(environment)).thenReturn(EnvironmentDto.builder().build());
        ValidationResult validationResult = ValidationResult.builder()
                .error("The custom docker registry CRN is not valid for example")
                .build();
        when(environmentFlowValidatorService.validateEnvironmentDataServices(any())).thenReturn(validationResult);

        BadRequestException badRequestException = assertThrows(BadRequestException.class,
                () -> environmentModificationServiceUnderTest.edit(environment, environmentDto));

        assertEquals("The custom docker registry CRN is not valid for example", badRequestException.getMessage());
    }

    @Test
    void editTagsWithTagUpdatePropagation() {
        Map<String, String> userDefinedTags = new HashMap<>(Map.of("owner", "john doe"));
        Map<String, String> applicationTags = new HashMap<>(Map.of("application", "app"));
        Map<String, String> defaultTags = new HashMap<>(Map.of("owner", "john doe", "creation-timestamp", "1773042126"));
        Json tags = new Json(Map.of("userDefinedTags", userDefinedTags, "applicationTags", applicationTags, "defaultTags", defaultTags));
        EnvironmentEditDto environmentEditDto = EnvironmentEditDto.builder()
                .withAccountId(ACCOUNT_ID)
                .withUserDefinedTags(userDefinedTags)
                .withUpdateTagsOnExistingResources(true)
                .build();
        Environment environment = new Environment();
        environment.setAccountId(ACCOUNT_ID);
        Json originalTags = new Json(Map.of("userDefinedTags", Map.of("owner", "jane doe")));
        environment.setTags(originalTags);

        when(environmentTagsDtoConverter.getTags(eq(environmentEditDto), any(EnvironmentTags.class))).thenReturn(tags);
        when(environmentService.updateTags(environment, tags)).thenReturn(environment);

        environmentModificationServiceUnderTest.edit(environment, environmentEditDto);

        InOrder inOrder = inOrder(environmentTagUpdatePermissionService, environmentReactorFlowManager, environmentService);
        inOrder.verify(environmentTagUpdatePermissionService).validate(environment);
        inOrder.verify(environmentService).save(environment);
        inOrder.verify(environmentReactorFlowManager).triggerEnvironmentTagsModification(environment, userDefinedTags, Set.of());
        inOrder.verify(environmentService).updateTags(environment, tags);
        assertThat(environment.getTags()).isEqualTo(originalTags);
    }

    @Test
    void editTagsWithTagUpdatePropagationDoesNotWriteTagsWhenFlowIsRejected() {
        Map<String, String> userDefinedTags = new HashMap<>(Map.of("owner", "john doe"));
        EnvironmentEditDto environmentEditDto = EnvironmentEditDto.builder()
                .withAccountId(ACCOUNT_ID)
                .withUserDefinedTags(userDefinedTags)
                .withUpdateTagsOnExistingResources(true)
                .build();
        Environment environment = new Environment();
        environment.setAccountId(ACCOUNT_ID);
        Json originalTags = new Json(Map.of("userDefinedTags", Map.of("owner", "jane doe")));
        environment.setTags(originalTags);

        when(environmentTagsDtoConverter.getTags(eq(environmentEditDto), any(EnvironmentTags.class)))
                .thenReturn(new Json(Map.of("userDefinedTags", userDefinedTags)));
        when(environmentReactorFlowManager.triggerEnvironmentTagsModification(environment, userDefinedTags, Set.of()))
                .thenThrow(new BadRequestException("Another flow is running"));

        assertThrows(BadRequestException.class, () -> environmentModificationServiceUnderTest.edit(environment, environmentEditDto));

        verify(environmentService, never()).updateTags(any(), any());
        assertThat(environment.getTags()).isEqualTo(originalTags);
    }

    @Test
    void editTagsWithInvalidTagsDoesNotTriggerFlow() {
        EnvironmentEditDto environmentEditDto = EnvironmentEditDto.builder()
                .withAccountId(ACCOUNT_ID)
                .withUserDefinedTags(new HashMap<>(Map.of("owner", "john doe")))
                .withUpdateTagsOnExistingResources(true)
                .build();
        Environment environment = new Environment();
        environment.setAccountId(ACCOUNT_ID);

        when(validatorService.validateTags(eq(environmentEditDto), any())).thenReturn(ValidationResult.builder().error("invalid tag").build());

        assertThrows(BadRequestException.class, () -> environmentModificationServiceUnderTest.edit(environment, environmentEditDto));

        verify(environmentTagUpdatePermissionService, never()).validate(any());
        verify(environmentReactorFlowManager, never()).triggerEnvironmentTagsModification(any(), any(), any());
        verify(environmentService, never()).save(any());
    }

    @Test
    void editTagsWithTagUpdatePropagationFailsWhenPermissionCheckFails() {
        Map<String, String> userDefinedTags = new HashMap<>(Map.of("owner", "john doe"));
        EnvironmentEditDto environmentEditDto = EnvironmentEditDto.builder()
                .withAccountId(ACCOUNT_ID)
                .withUserDefinedTags(userDefinedTags)
                .withUpdateTagsOnExistingResources(true)
                .build();
        Environment environment = new Environment();
        environment.setAccountId(ACCOUNT_ID);

        EnvironmentTagUpdatePermissionMissingException permissionException = new EnvironmentTagUpdatePermissionMissingException(
                "missing action:ec2:CreateTags", List.of("ec2:CreateTags : *"), null);
        doThrow(permissionException).when(environmentTagUpdatePermissionService).validate(environment);

        EnvironmentTagUpdatePermissionMissingException thrown = assertThrows(EnvironmentTagUpdatePermissionMissingException.class,
                () -> environmentModificationServiceUnderTest.edit(environment, environmentEditDto));

        assertEquals("missing action:ec2:CreateTags", thrown.getMessage());
        assertEquals(List.of("ec2:CreateTags : *"), thrown.getFailedActions());
        verify(environmentReactorFlowManager, never()).triggerEnvironmentTagsModification(any(), any(), any());
        verify(environmentService, never()).save(any());
        verify(environmentTagsDtoConverter, never()).getTags(any(), any());
    }

    @Test
    void editTagsWithoutTagUpdatePropagationDoesNotTriggerFlow() {
        Map<String, String> userDefinedTags = new HashMap<>(Map.of("owner", "john doe"));
        Map<String, String> applicationTags = new HashMap<>(Map.of("application", "app"));
        Map<String, String> defaultTags = new HashMap<>(Map.of("owner", "john doe", "creation-timestamp", "1773042126"));
        Json tags = new Json(Map.of("userDefinedTags", userDefinedTags, "applicationTags", applicationTags, "defaultTags", defaultTags));
        EnvironmentEditDto environmentEditDto = EnvironmentEditDto.builder()
                .withAccountId(ACCOUNT_ID)
                .withUserDefinedTags(userDefinedTags)
                .build();
        Environment environment = new Environment();
        environment.setAccountId(ACCOUNT_ID);

        when(environmentTagsDtoConverter.getTags(eq(environmentEditDto), any(EnvironmentTags.class))).thenReturn(tags);

        environmentModificationServiceUnderTest.edit(environment, environmentEditDto);

        verify(environmentTagUpdatePermissionService, never()).validate(any());
        verify(environmentReactorFlowManager, never()).triggerEnvironmentTagsModification(any(), any(), any());
        ArgumentCaptor<Environment> savedCaptor = ArgumentCaptor.forClass(Environment.class);
        verify(environmentService).save(savedCaptor.capture());
        Environment saved = savedCaptor.getValue();
        assertThat(saved.getTags()).isEqualTo(tags);
    }

    @Test
    void editTagsWithEmptyMapDoesNotTriggerFlow() {
        EnvironmentEditDto environmentEditDto = EnvironmentEditDto.builder()
                .withAccountId(ACCOUNT_ID)
                .withUserDefinedTags(Map.of())
                .withUpdateTagsOnExistingResources(true)
                .build();
        Environment environment = new Environment();
        environment.setAccountId(ACCOUNT_ID);

        environmentModificationServiceUnderTest.edit(environment, environmentEditDto);

        verify(environmentReactorFlowManager, never()).triggerEnvironmentTagsModification(any(), any(), any());
    }

    @Test
    void deleteTagsByEnvironmentName() {
        Environment environment = new Environment();
        environment.setCloudPlatform("AWS");
        environment.setTags(new Json(new EnvironmentTags(new HashMap<>(Map.of("owner", "john doe", "project", "atlas")),
                new HashMap<>(Map.of("creation-timestamp", "1773042126")))));
        EnvironmentDto environmentDto = EnvironmentDto.builder().build();
        when(environmentService.findByNameAndAccountIdAndArchivedIsFalse(ENVIRONMENT_NAME, ACCOUNT_ID)).thenReturn(Optional.of(environment));
        when(environmentDtoConverter.environmentToDto(environment)).thenReturn(environmentDto);
        when(validatorService.validateTagKeysToRemove(eq(Set.of("owner")), any(EnvironmentTags.class), eq("AWS")))
                .thenReturn(ValidationResult.builder().build());
        Json updatedTags = new Json(new EnvironmentTags(new HashMap<>(Map.of("project", "atlas")),
                new HashMap<>(Map.of("creation-timestamp", "1773042126"))));
        when(environmentTagsDtoConverter.getTagsAfterRemovingUserDefinedKeys(any(EnvironmentTags.class), eq(Set.of("owner")), eq("AWS")))
                .thenReturn(updatedTags);
        when(environmentService.updateTags(environment, updatedTags)).thenReturn(environment);
        when(environmentReactorFlowManager.triggerEnvironmentTagsModification(environment, Map.of(), Set.of("owner")))
                .thenReturn(new FlowIdentifier(FlowType.FLOW, "flowId"));

        EnvironmentDto result = environmentModificationServiceUnderTest.deleteUserDefinedTagsByEnvironmentName(ACCOUNT_ID, ENVIRONMENT_NAME, Set.of("owner"));

        assertThat(result).isSameAs(environmentDto);
        InOrder inOrder = inOrder(environmentTagUpdatePermissionService, environmentReactorFlowManager, environmentService);
        inOrder.verify(environmentTagUpdatePermissionService).validate(environment);
        inOrder.verify(environmentReactorFlowManager).triggerEnvironmentTagsModification(environment, Map.of(), Set.of("owner"));
        inOrder.verify(environmentService).updateTags(environment, updatedTags);
        verify(environmentService, never()).save(any());
    }

    @Test
    void deleteTagsByEnvironmentNameFailsWhenPermissionCheckFails() {
        Environment environment = new Environment();
        environment.setCloudPlatform("AWS");
        environment.setTags(new Json(new EnvironmentTags(new HashMap<>(Map.of("owner", "john doe")),
                new HashMap<>(Map.of("creation-timestamp", "1773042126")))));
        when(environmentService.findByNameAndAccountIdAndArchivedIsFalse(ENVIRONMENT_NAME, ACCOUNT_ID)).thenReturn(Optional.of(environment));
        when(validatorService.validateTagKeysToRemove(eq(Set.of("owner")), any(EnvironmentTags.class), eq("AWS")))
                .thenReturn(ValidationResult.builder().build());
        EnvironmentTagUpdatePermissionMissingException permissionException = new EnvironmentTagUpdatePermissionMissingException(
                "missing action:ec2:DeleteTags", List.of("ec2:DeleteTags : *"), null);
        doThrow(permissionException).when(environmentTagUpdatePermissionService).validate(environment);

        EnvironmentTagUpdatePermissionMissingException thrown = assertThrows(EnvironmentTagUpdatePermissionMissingException.class,
                () -> environmentModificationServiceUnderTest.deleteUserDefinedTagsByEnvironmentName(ACCOUNT_ID, ENVIRONMENT_NAME, Set.of("owner")));

        assertEquals("missing action:ec2:DeleteTags", thrown.getMessage());
        assertEquals(List.of("ec2:DeleteTags : *"), thrown.getFailedActions());
        verify(environmentTagsDtoConverter, never()).getTagsAfterRemovingUserDefinedKeys(any(), any(), any());
        verify(environmentReactorFlowManager, never()).triggerEnvironmentTagsModification(any(), any(), any());
        verify(environmentService, never()).updateTags(any(), any());
    }

    @Test
    void deleteTagsByEnvironmentNameDoesNotWriteTagsWhenFlowIsRejected() {
        Environment environment = new Environment();
        environment.setCloudPlatform("AWS");
        environment.setTags(new Json(new EnvironmentTags(new HashMap<>(Map.of("owner", "john doe", "project", "atlas")),
                new HashMap<>(Map.of("creation-timestamp", "1773042126")))));
        when(environmentService.findByNameAndAccountIdAndArchivedIsFalse(ENVIRONMENT_NAME, ACCOUNT_ID)).thenReturn(Optional.of(environment));
        when(validatorService.validateTagKeysToRemove(eq(Set.of("owner")), any(EnvironmentTags.class), eq("AWS")))
                .thenReturn(ValidationResult.builder().build());
        when(environmentTagsDtoConverter.getTagsAfterRemovingUserDefinedKeys(any(EnvironmentTags.class), eq(Set.of("owner")), eq("AWS")))
                .thenReturn(new Json(new EnvironmentTags(new HashMap<>(Map.of("project", "atlas")),
                        new HashMap<>(Map.of("creation-timestamp", "1773042126")))));
        when(environmentReactorFlowManager.triggerEnvironmentTagsModification(environment, Map.of(), Set.of("owner")))
                .thenThrow(new BadRequestException("Another flow is running"));

        assertThrows(BadRequestException.class,
                () -> environmentModificationServiceUnderTest.deleteUserDefinedTagsByEnvironmentName(ACCOUNT_ID, ENVIRONMENT_NAME, Set.of("owner")));

        verify(environmentService, never()).updateTags(any(), any());
    }

    @Test
    void deleteTagsByEnvironmentNameValidationFailure() {
        Environment environment = new Environment();
        environment.setCloudPlatform("AWS");
        environment.setTags(new Json(new EnvironmentTags(new HashMap<>(Map.of("project", "atlas")),
                new HashMap<>(Map.of("creation-timestamp", "1773042126")))));
        when(environmentService.findByNameAndAccountIdAndArchivedIsFalse(ENVIRONMENT_NAME, ACCOUNT_ID)).thenReturn(Optional.of(environment));
        when(validatorService.validateTagKeysToRemove(eq(Set.of("creation-timestamp")), any(EnvironmentTags.class), eq("AWS")))
                .thenReturn(ValidationResult.builder().error("default").build());

        BadRequestException exception = assertThrows(BadRequestException.class,
                () -> environmentModificationServiceUnderTest.deleteUserDefinedTagsByEnvironmentName(ACCOUNT_ID, ENVIRONMENT_NAME,
                        Set.of("creation-timestamp")));

        assertThat(exception.getMessage()).contains("default");
        verify(environmentService, never()).save(any());
    }

    @NullSource
    @ValueSource(booleans = {true, false})
    @ParameterizedTest
    void testEditFreeIpaEnableMultiAz(Boolean freeIpaEnableMultiAz) {
        EnvironmentEditDto environmentEditDto = EnvironmentEditDto.builder()
                .withAccountId(ACCOUNT_ID)
                .withFreeIpaEnableMultiAz(freeIpaEnableMultiAz)
                .build();
        Environment environment = new Environment();
        environment.setAccountId(ACCOUNT_ID);

        environmentModificationServiceUnderTest.edit(environment, environmentEditDto);

        if (Boolean.TRUE.equals(freeIpaEnableMultiAz)) {
            assertTrue(environment.isFreeIpaEnableMultiAz());
        } else {
            assertFalse(environment.isFreeIpaEnableMultiAz());
        }
    }

    @NullSource
    @ValueSource(strings = {"AWS_NATIVE", "AZURE", "GCP"})
    @ParameterizedTest
    void testEditFreeIpaPlatformVariant(String freeIpaPlatformVariant) {
        EnvironmentEditDto environmentEditDto = EnvironmentEditDto.builder()
                .withAccountId(ACCOUNT_ID)
                .withFreeIpaPlatformVariant(freeIpaPlatformVariant)
                .build();
        Environment environment = new Environment();
        environment.setAccountId(ACCOUNT_ID);
        environment.setFreeIpaPlatformVariant("AWS");

        environmentModificationServiceUnderTest.edit(environment, environmentEditDto);

        if (freeIpaPlatformVariant != null) {
            assertEquals(freeIpaPlatformVariant, environment.getFreeIpaPlatformVariant());
        } else {
            assertEquals("AWS", environment.getFreeIpaPlatformVariant());
        }
    }

    @Test
    void editAppliesMaintenanceWindowScheduleBeforeSave() {
        EnvironmentMaintenanceWindowScheduleEditRequest scheduleRequest = maintenanceWindowScheduleEditRequest();
        Environment environment = environmentForMaintenanceScheduleEdit();
        EnvironmentEditDto editDto = EnvironmentEditDto.builder()
                .withAccountId(ACCOUNT_ID)
                .withMaintenanceWindowSchedule(scheduleRequest)
                .build();
        stubMaintenanceScheduleEditValidation(editDto);
        when(environmentDtoConverter.environmentToDto(environment)).thenReturn(EnvironmentDto.builder().build());

        environmentModificationServiceUnderTest.edit(environment, editDto);

        InOrder order = inOrder(environmentMaintenanceWindowScheduleService, environmentService);
        order.verify(environmentMaintenanceWindowScheduleService)
                .applyEnvironmentScheduleOnEdit(environment.getResourceCrn(), scheduleRequest);
        order.verify(environmentService).save(environment);
        verify(environmentMaintenanceWindowScheduleService, never()).clearEnvironmentScheduleIfPresent(anyString());
    }

    @Test
    void editClearsMaintenanceWindowScheduleBeforeSave() {
        Environment environment = environmentForMaintenanceScheduleEdit();
        EnvironmentEditDto editDto = EnvironmentEditDto.builder()
                .withAccountId(ACCOUNT_ID)
                .withClearMaintenanceWindowSchedule(true)
                .build();
        stubMaintenanceScheduleEditValidation(editDto);
        when(environmentDtoConverter.environmentToDto(environment)).thenReturn(EnvironmentDto.builder().build());

        environmentModificationServiceUnderTest.edit(environment, editDto);

        InOrder order = inOrder(environmentMaintenanceWindowScheduleService, environmentService);
        order.verify(environmentMaintenanceWindowScheduleService).clearEnvironmentScheduleIfPresent(environment.getResourceCrn());
        order.verify(environmentService).save(environment);
        verify(environmentMaintenanceWindowScheduleService, never()).applyEnvironmentScheduleOnEdit(anyString(), any());
    }

    @Test
    void editDoesNotSaveWhenMaintenanceWindowScheduleApplyFails() {
        doThrow(new BadRequestException("invalid schedule")).when(environmentMaintenanceWindowScheduleService)
                .applyEnvironmentScheduleOnEdit(anyString(), any());

        EnvironmentMaintenanceWindowScheduleEditRequest scheduleRequest = maintenanceWindowScheduleEditRequest();
        Environment environment = environmentForMaintenanceScheduleEdit();
        EnvironmentEditDto editDto = EnvironmentEditDto.builder()
                .withAccountId(ACCOUNT_ID)
                .withMaintenanceWindowSchedule(scheduleRequest)
                .build();
        stubMaintenanceScheduleEditValidation(editDto);

        assertThrows(BadRequestException.class, () -> environmentModificationServiceUnderTest.edit(environment, editDto));

        verify(environmentMaintenanceWindowScheduleService).applyEnvironmentScheduleOnEdit(environment.getResourceCrn(), scheduleRequest);
        verify(environmentService, never()).save(any());
    }

    @Test
    void editDoesNotSaveWhenMaintenanceWindowScheduleClearFails() {
        doThrow(new RuntimeException("maintenance unavailable")).when(environmentMaintenanceWindowScheduleService)
                .clearEnvironmentScheduleIfPresent(anyString());

        Environment environment = environmentForMaintenanceScheduleEdit();
        EnvironmentEditDto editDto = EnvironmentEditDto.builder()
                .withAccountId(ACCOUNT_ID)
                .withClearMaintenanceWindowSchedule(true)
                .build();
        stubMaintenanceScheduleEditValidation(editDto);

        assertThrows(RuntimeException.class, () -> environmentModificationServiceUnderTest.edit(environment, editDto));

        verify(environmentMaintenanceWindowScheduleService).clearEnvironmentScheduleIfPresent(environment.getResourceCrn());
        verify(environmentService, never()).save(any());
    }

    @Test
    void editRestoresMaintenanceWindowScheduleWhenSaveFails() {
        Environment environment = environmentForMaintenanceScheduleEdit();
        String environmentCrn = environment.getResourceCrn();
        MaintenanceWindowScheduleResponse priorSchedule = priorMaintenanceWindowSchedule();
        EnvironmentMaintenanceWindowScheduleEditRequest scheduleRequest = maintenanceWindowScheduleEditRequest();
        EnvironmentEditDto editDto = EnvironmentEditDto.builder()
                .withAccountId(ACCOUNT_ID)
                .withMaintenanceWindowSchedule(scheduleRequest)
                .build();
        stubMaintenanceScheduleEditValidation(editDto);
        when(environmentMaintenanceWindowScheduleService.getEnvironmentSchedule(environmentCrn))
                .thenReturn(Optional.of(priorSchedule));
        when(environmentService.save(environment)).thenThrow(new RuntimeException("db unavailable"));

        RuntimeException thrown = assertThrows(RuntimeException.class,
                () -> environmentModificationServiceUnderTest.edit(environment, editDto));

        assertEquals("db unavailable", thrown.getMessage());
        InOrder order = inOrder(environmentMaintenanceWindowScheduleService, environmentService);
        order.verify(environmentMaintenanceWindowScheduleService).getEnvironmentSchedule(environmentCrn);
        order.verify(environmentMaintenanceWindowScheduleService)
                .applyEnvironmentScheduleOnEdit(environmentCrn, scheduleRequest);
        order.verify(environmentService).save(environment);
        order.verify(environmentMaintenanceWindowScheduleService)
                .restoreEnvironmentSchedule(environmentCrn, Optional.of(priorSchedule));
    }

    @Test
    void editRestoresMaintenanceWindowScheduleWhenSaveFailsAfterClear() {
        Environment environment = environmentForMaintenanceScheduleEdit();
        String environmentCrn = environment.getResourceCrn();
        MaintenanceWindowScheduleResponse priorSchedule = priorMaintenanceWindowSchedule();
        EnvironmentEditDto editDto = EnvironmentEditDto.builder()
                .withAccountId(ACCOUNT_ID)
                .withClearMaintenanceWindowSchedule(true)
                .build();
        stubMaintenanceScheduleEditValidation(editDto);
        when(environmentMaintenanceWindowScheduleService.getEnvironmentSchedule(environmentCrn))
                .thenReturn(Optional.of(priorSchedule));
        when(environmentService.save(environment)).thenThrow(new RuntimeException("db unavailable"));

        assertThrows(RuntimeException.class, () -> environmentModificationServiceUnderTest.edit(environment, editDto));

        InOrder order = inOrder(environmentMaintenanceWindowScheduleService, environmentService);
        order.verify(environmentMaintenanceWindowScheduleService).getEnvironmentSchedule(environmentCrn);
        order.verify(environmentMaintenanceWindowScheduleService).clearEnvironmentScheduleIfPresent(environmentCrn);
        order.verify(environmentService).save(environment);
        order.verify(environmentMaintenanceWindowScheduleService)
                .restoreEnvironmentSchedule(environmentCrn, Optional.of(priorSchedule));
    }

    @Test
    void editPreservesOriginalSaveExceptionWhenMaintenanceRestoreAlsoFails() {
        Environment environment = environmentForMaintenanceScheduleEdit();
        String environmentCrn = environment.getResourceCrn();
        MaintenanceWindowScheduleResponse priorSchedule = priorMaintenanceWindowSchedule();
        EnvironmentMaintenanceWindowScheduleEditRequest scheduleRequest = maintenanceWindowScheduleEditRequest();
        EnvironmentEditDto editDto = EnvironmentEditDto.builder()
                .withAccountId(ACCOUNT_ID)
                .withMaintenanceWindowSchedule(scheduleRequest)
                .build();
        stubMaintenanceScheduleEditValidation(editDto);
        when(environmentMaintenanceWindowScheduleService.getEnvironmentSchedule(environmentCrn))
                .thenReturn(Optional.of(priorSchedule));
        when(environmentService.save(environment)).thenThrow(new RuntimeException("db unavailable"));
        doThrow(new RuntimeException("restore failed")).when(environmentMaintenanceWindowScheduleService)
                .restoreEnvironmentSchedule(environmentCrn, Optional.of(priorSchedule));

        RuntimeException thrown = assertThrows(RuntimeException.class,
                () -> environmentModificationServiceUnderTest.edit(environment, editDto));

        // Compensation failure must not mask the original save exception
        assertEquals("db unavailable", thrown.getMessage());
        verify(environmentMaintenanceWindowScheduleService)
                .restoreEnvironmentSchedule(environmentCrn, Optional.of(priorSchedule));
    }

    @Test
    void editClearsMaintenanceWindowScheduleWhenSaveFailsAfterCreateOnEdit() {
        Environment environment = environmentForMaintenanceScheduleEdit();
        String environmentCrn = environment.getResourceCrn();
        EnvironmentMaintenanceWindowScheduleEditRequest scheduleRequest = maintenanceWindowScheduleEditRequest();
        EnvironmentEditDto editDto = EnvironmentEditDto.builder()
                .withAccountId(ACCOUNT_ID)
                .withMaintenanceWindowSchedule(scheduleRequest)
                .build();
        stubMaintenanceScheduleEditValidation(editDto);
        when(environmentService.save(environment)).thenThrow(new RuntimeException("db unavailable"));

        assertThrows(RuntimeException.class, () -> environmentModificationServiceUnderTest.edit(environment, editDto));

        InOrder order = inOrder(environmentMaintenanceWindowScheduleService, environmentService);
        order.verify(environmentMaintenanceWindowScheduleService).getEnvironmentSchedule(environmentCrn);
        order.verify(environmentMaintenanceWindowScheduleService)
                .applyEnvironmentScheduleOnEdit(environmentCrn, scheduleRequest);
        order.verify(environmentService).save(environment);
        order.verify(environmentMaintenanceWindowScheduleService)
                .restoreEnvironmentSchedule(environmentCrn, Optional.empty());
    }

    @Test
    void editDoesNotRestoreMaintenanceWindowScheduleWhenPostSaveFails() {
        Environment environment = environmentForMaintenanceScheduleEdit();
        EnvironmentMaintenanceWindowScheduleEditRequest scheduleRequest = maintenanceWindowScheduleEditRequest();
        EnvironmentEditDto editDto = EnvironmentEditDto.builder()
                .withAccountId(ACCOUNT_ID)
                .withMaintenanceWindowSchedule(scheduleRequest)
                .build();
        stubMaintenanceScheduleEditValidation(editDto);
        when(environmentDtoConverter.environmentToDto(environment))
                .thenThrow(new RuntimeException("dto conversion failed"));

        assertThrows(RuntimeException.class, () -> environmentModificationServiceUnderTest.edit(environment, editDto));

        verify(environmentService).save(environment);
        verify(environmentMaintenanceWindowScheduleService).applyEnvironmentScheduleOnEdit(
                environment.getResourceCrn(), scheduleRequest);
        verify(environmentMaintenanceWindowScheduleService, never())
                .restoreEnvironmentSchedule(anyString(), any());
    }

    @Test
    void editDoesNotRestoreMaintenanceWindowScheduleWhenSaveFailsWithoutScheduleEdit() {
        Environment environment = environmentForMaintenanceScheduleEdit();
        EnvironmentEditDto editDto = EnvironmentEditDto.builder()
                .withAccountId(ACCOUNT_ID)
                .build();
        when(validatorService.validateTags(eq(editDto), any())).thenReturn(ValidationResult.builder().build());
        when(validatorService.validateMaintenanceWindowScheduleEdit(editDto)).thenReturn(ValidationResult.builder().build());
        when(environmentService.save(environment)).thenThrow(new RuntimeException("db unavailable"));

        assertThrows(RuntimeException.class, () -> environmentModificationServiceUnderTest.edit(environment, editDto));

        verify(environmentMaintenanceWindowScheduleService, never()).getEnvironmentSchedule(anyString());
        verify(environmentMaintenanceWindowScheduleService, never()).restoreEnvironmentSchedule(anyString(), any());
        verify(environmentMaintenanceWindowScheduleService, never()).applyEnvironmentScheduleOnEdit(anyString(), any());
        verify(environmentMaintenanceWindowScheduleService, never()).clearEnvironmentScheduleIfPresent(anyString());
    }

    @Test
    void editRejectedWhenEnvironmentHasRunningOperation() {
        Environment environment = environmentWithRunningFlow();
        EnvironmentEditDto editDto = EnvironmentEditDto.builder()
                .withAccountId(ACCOUNT_ID)
                .build();

        FlowsAlreadyRunningException exception = assertThrows(FlowsAlreadyRunningException.class,
                () -> environmentModificationServiceUnderTest.edit(environment, editDto));

        assertEquals("Request not allowed, environment 'envname' already has a running operation. Running operation(s): [environment creation]",
                exception.getMessage());
        verify(environmentService, never()).save(any());
    }

    @Test
    void editAllowedForInternalActorFreeIpaWriteBackWhenEnvironmentHasRunningOperation() {
        Environment environment = environmentWithRunningFlow();
        EnvironmentEditDto editDto = EnvironmentEditDto.builder()
                .withAccountId(ACCOUNT_ID)
                .withFreeIpaPlatformVariant("AWS_NATIVE")
                .build();

        ThreadBasedUserCrnProvider.doAs(INTERNAL_ACTOR_CRN, () -> environmentModificationServiceUnderTest.edit(environment, editDto));

        verify(environmentService).save(environment);
        assertEquals("AWS_NATIVE", environment.getFreeIpaPlatformVariant());
    }

    @Test
    void editRejectedForInternalActorWithoutFreeIpaChangeWhenEnvironmentHasRunningOperation() {
        Environment environment = environmentWithRunningFlow();
        EnvironmentEditDto editDto = EnvironmentEditDto.builder()
                .withAccountId(ACCOUNT_ID)
                .withDescription("new description")
                .build();

        assertThrows(FlowsAlreadyRunningException.class,
                () -> ThreadBasedUserCrnProvider.doAs(INTERNAL_ACTOR_CRN, () -> environmentModificationServiceUnderTest.edit(environment, editDto)));

        verify(environmentService, never()).save(any());
    }

    @Test
    void changeCredentialByEnvironmentNameRejectedWhenEnvironmentHasRunningOperation() {
        Environment environment = environmentWithRunningFlow();
        EnvironmentChangeCredentialDto environmentChangeDto = EnvironmentChangeCredentialDto.builder()
                .withCredentialName("credentialName")
                .build();
        when(environmentService.findByNameAndAccountIdAndArchivedIsFalse(ENVIRONMENT_NAME, ACCOUNT_ID)).thenReturn(Optional.of(environment));

        assertThrows(FlowsAlreadyRunningException.class,
                () -> environmentModificationServiceUnderTest.changeCredentialByEnvironmentName(ACCOUNT_ID, ENVIRONMENT_NAME, environmentChangeDto));

        verify(environmentService, never()).save(any());
    }

    @Test
    void changeCredentialByEnvironmentNameRejectedForInternalActorWhenEnvironmentHasRunningOperation() {
        Environment environment = environmentWithRunningFlow();
        EnvironmentChangeCredentialDto environmentChangeDto = EnvironmentChangeCredentialDto.builder()
                .withCredentialName("credentialName")
                .build();
        when(environmentService.findByNameAndAccountIdAndArchivedIsFalse(ENVIRONMENT_NAME, ACCOUNT_ID)).thenReturn(Optional.of(environment));

        assertThrows(FlowsAlreadyRunningException.class, () -> ThreadBasedUserCrnProvider.doAs(INTERNAL_ACTOR_CRN,
                () -> environmentModificationServiceUnderTest.changeCredentialByEnvironmentName(ACCOUNT_ID, ENVIRONMENT_NAME, environmentChangeDto)));

        verify(environmentService, never()).save(any());
    }

    @Test
    void changeTelemetryFeaturesByEnvironmentCrnRejectedWhenEnvironmentHasRunningOperation() {
        Environment environment = environmentWithRunningFlow();
        environment.setTelemetry(new EnvironmentTelemetry());
        when(environmentService.findByResourceCrnAndAccountIdAndArchivedIsFalse(CRN, ACCOUNT_ID)).thenReturn(Optional.of(environment));

        assertThrows(FlowsAlreadyRunningException.class,
                () -> environmentModificationServiceUnderTest.changeTelemetryFeaturesByEnvironmentCrn(ACCOUNT_ID, CRN, new EnvironmentFeatures()));

        verify(environmentService, never()).save(any());
    }

    @Test
    void updateAzureResourceEncryptionParametersByEnvironmentCrnRejectedWhenEnvironmentHasRunningOperation() {
        Environment environment = environmentWithRunningFlow();
        environment.setParameters(new AzureParameters());
        UpdateAzureResourceEncryptionDto updateAzureResourceEncryptionDto = UpdateAzureResourceEncryptionDto.builder()
                .withAzureResourceEncryptionParametersDto(AzureResourceEncryptionParametersDto.builder()
                        .withEncryptionKeyUrl("dummyKeyUrl")
                        .build())
                .build();
        when(environmentService.findByResourceCrnAndAccountIdAndArchivedIsFalse(CRN, ACCOUNT_ID)).thenReturn(Optional.of(environment));

        assertThrows(FlowsAlreadyRunningException.class, () -> environmentModificationServiceUnderTest
                .updateAzureResourceEncryptionParametersByEnvironmentCrn(ACCOUNT_ID, CRN, updateAzureResourceEncryptionDto));

        verify(environmentEncryptionService, never()).createEncryptionResources(any());
        verify(azureParametersRepository, never()).save(any());
    }

    @Test
    void updateAzureResourceEncryptionParametersByEnvironmentCrnRejectedForInternalActorWhenEnvironmentHasRunningOperation() {
        Environment environment = environmentWithRunningFlow();
        environment.setParameters(new AzureParameters());
        UpdateAzureResourceEncryptionDto updateAzureResourceEncryptionDto = UpdateAzureResourceEncryptionDto.builder()
                .withAzureResourceEncryptionParametersDto(AzureResourceEncryptionParametersDto.builder()
                        .withEncryptionKeyUrl("dummyKeyUrl")
                        .build())
                .build();
        when(environmentService.findByResourceCrnAndAccountIdAndArchivedIsFalse(CRN, ACCOUNT_ID)).thenReturn(Optional.of(environment));

        assertThrows(FlowsAlreadyRunningException.class, () -> ThreadBasedUserCrnProvider.doAs(INTERNAL_ACTOR_CRN,
                () -> environmentModificationServiceUnderTest.updateAzureResourceEncryptionParametersByEnvironmentCrn(ACCOUNT_ID, CRN,
                        updateAzureResourceEncryptionDto)));

        verify(environmentEncryptionService, never()).createEncryptionResources(any());
        verify(azureParametersRepository, never()).save(any());
    }

    private Environment environmentWithRunningFlow() {
        Environment environment = new Environment();
        environment.setId(ENVIRONMENT_ID);
        environment.setName(ENVIRONMENT_NAME);
        environment.setAccountId(ACCOUNT_ID);
        Set<FlowLogIdWithTypeAndTimestamp> runningFlows = Set.of(mock(FlowLogIdWithTypeAndTimestamp.class));
        when(flowLogService.findAllRunningFlowsByResourceId(ENVIRONMENT_ID)).thenReturn(runningFlows);
        when(flowNameFormatService.formatFlows(runningFlows)).thenReturn("environment creation");
        return environment;
    }

    private void stubMaintenanceScheduleEditValidation(EnvironmentEditDto editDto) {
        when(validatorService.validateTags(eq(editDto), any())).thenReturn(ValidationResult.builder().build());
        when(validatorService.validateMaintenanceWindowScheduleEdit(editDto)).thenReturn(ValidationResult.builder().build());
        when(environmentMaintenanceWindowScheduleService.getEnvironmentSchedule(anyString())).thenReturn(Optional.empty());
    }

    private static MaintenanceWindowScheduleResponse priorMaintenanceWindowSchedule() {
        MaintenanceWindowScheduleResponse response = new MaintenanceWindowScheduleResponse();
        response.setName("prior");
        response.setRecurrenceKind(MaintenanceRecurrenceKind.WEEKLY.name());
        response.setDurationMinutes(60);
        response.setStartLocalTime("01:00");
        response.setDayOfWeek("SATURDAY");
        response.setTimezone("UTC");
        return response;
    }

    private static Environment environmentForMaintenanceScheduleEdit() {
        Environment environment = new Environment();
        environment.setAccountId(ACCOUNT_ID);
        environment.setResourceCrn("crn:cdp:environments:us-west-1:123:environment:abc");
        return environment;
    }

    private static EnvironmentMaintenanceWindowScheduleEditRequest maintenanceWindowScheduleEditRequest() {
        EnvironmentMaintenanceWindowScheduleEditRequest request = new EnvironmentMaintenanceWindowScheduleEditRequest();
        request.setRecurrenceKind(MaintenanceRecurrenceKind.WEEKLY.name());
        request.setDurationMinutes(120);
        request.setStartLocalTime("02:00");
        request.setDayOfWeek("SUNDAY");
        request.setTimezone("UTC");
        return request;
    }

    private Environment environmentMock() {
        Environment environment = mock(Environment.class);
        when(environment.getAccountId()).thenReturn("accountId");
        when(environment.getCreator()).thenReturn("creator");
        when(environment.getResourceCrn()).thenReturn("crn");
        when(environment.getDescription()).thenReturn("test");
        return environment;
    }

    @Configuration
    @Import(EnvironmentModificationService.class)
    static class Config {
    }
}