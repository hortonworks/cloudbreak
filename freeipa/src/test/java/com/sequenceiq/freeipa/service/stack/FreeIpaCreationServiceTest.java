package com.sequenceiq.freeipa.service.stack;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.function.Supplier;

import org.apache.commons.lang3.tuple.Pair;
import org.apache.commons.lang3.tuple.Triple;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.task.AsyncTaskExecutor;

import com.sequenceiq.cloudbreak.auth.altus.EntitlementService;
import com.sequenceiq.cloudbreak.auth.altus.GrpcUmsClient;
import com.sequenceiq.cloudbreak.common.exception.BadRequestException;
import com.sequenceiq.cloudbreak.common.json.Json;
import com.sequenceiq.cloudbreak.common.service.TransactionService;
import com.sequenceiq.cloudbreak.telemetry.fluent.cloud.CloudStorageFolderResolverService;
import com.sequenceiq.common.model.Architecture;
import com.sequenceiq.common.model.OsType;
import com.sequenceiq.freeipa.api.v1.freeipa.stack.model.create.CreateFreeIpaRequest;
import com.sequenceiq.freeipa.api.v1.freeipa.stack.model.create.FreeIpaMaintenanceWindowScheduleRequest;
import com.sequenceiq.freeipa.api.v1.freeipa.stack.model.image.Image;
import com.sequenceiq.freeipa.converter.image.ImageConverter;
import com.sequenceiq.freeipa.converter.stack.CreateFreeIpaRequestToStackConverter;
import com.sequenceiq.freeipa.converter.stack.StackToDescribeFreeIpaResponseConverter;
import com.sequenceiq.freeipa.dto.Credential;
import com.sequenceiq.freeipa.dto.ImageWrapper;
import com.sequenceiq.freeipa.entity.FreeIpa;
import com.sequenceiq.freeipa.entity.ImageEntity;
import com.sequenceiq.freeipa.entity.Stack;
import com.sequenceiq.freeipa.flow.chain.FlowChainTriggers;
import com.sequenceiq.freeipa.flow.freeipa.provision.event.ProvisionTriggerEvent;
import com.sequenceiq.freeipa.service.CredentialService;
import com.sequenceiq.freeipa.service.SecurityConfigService;
import com.sequenceiq.freeipa.service.client.CachedEnvironmentClientService;
import com.sequenceiq.freeipa.service.freeipa.FreeIpaService;
import com.sequenceiq.freeipa.service.freeipa.backup.cloud.CloudBackupFolderResolverService;
import com.sequenceiq.freeipa.service.freeipa.flow.FreeIpaFlowManager;
import com.sequenceiq.freeipa.service.image.ImageService;
import com.sequenceiq.freeipa.service.multiaz.MultiAzCalculatorService;
import com.sequenceiq.freeipa.service.multiaz.MultiAzValidator;
import com.sequenceiq.freeipa.service.recipe.FreeIpaRecipeService;
import com.sequenceiq.freeipa.service.telemetry.AccountTelemetryService;
import com.sequenceiq.freeipa.service.validation.FreeIpaHyperVGenerationValidator;
import com.sequenceiq.freeipa.service.validation.SeLinuxValidationService;
import com.sequenceiq.freeipa.service.validation.SshPublicKeyValidationService;
import com.sequenceiq.freeipa.util.CrnService;

@ExtendWith(MockitoExtension.class)
class FreeIpaCreationServiceTest {

    private static final String ACCOUNT_ID = "1234";

    private static final String USER_CRN = "crn:cdp:iam:us-west-1:" + ACCOUNT_ID + ":user:1";

    private static final String ENV_CRN = "crn:cdp:environments:us-west-1:" + ACCOUNT_ID + ":environment:1";

    @Mock
    private StackService stackService;

    @Mock
    private CreateFreeIpaRequestToStackConverter stackConverter;

    @Mock
    private StackTemplateService templateService;

    @Mock
    private FreeIpaFlowManager flowManager;

    @Mock
    private ImageService imageService;

    @Mock
    private CredentialService credentialService;

    @Mock
    private FreeIpaService freeIpaService;

    @Mock
    private StackToDescribeFreeIpaResponseConverter stackToDescribeFreeIpaResponseConverter;

    @Mock
    private CrnService crnService;

    @Mock
    private GrpcUmsClient umsClient;

    @Mock
    private AsyncTaskExecutor intermediateBuilderExecutor;

    @Mock
    private TransactionService transactionService;

    @Mock
    private CloudStorageFolderResolverService cloudStorageFolderResolverService;

    @Mock
    private CloudBackupFolderResolverService cloudBackupFolderResolverService;

    @Mock
    private AccountTelemetryService accountTelemetryService;

    @Mock
    private MultiAzCalculatorService multiAzCalculatorService;

    @Mock
    private CachedEnvironmentClientService cachedEnvironmentClientService;

    @Mock
    private MultiAzValidator multiAzValidator;

    @Mock
    private FreeIpaRecommendationService freeIpaRecommendationService;

    @Mock
    private FreeIpaRecipeService freeIpaRecipeService;

    @Mock
    private ImageConverter imageConverter;

    @Mock
    private SecurityConfigService securityConfigService;

    @Mock
    private EntitlementService entitlementService;

    @Mock
    private SeLinuxValidationService seLinuxValidationService;

    @Mock
    private FreeIpaHyperVGenerationValidator freeIpaHyperVGenerationValidator;

    @Mock
    private SshPublicKeyValidationService sshPublicKeyValidationService;

    @InjectMocks
    private FreeIpaCreationService underTest;

    @Test
    void testLaunchFreeIpaShouldNotSaveAnythingWhenSshPublicKeyIsNotAcceptableForTheImage() {
        CreateFreeIpaRequest request = new CreateFreeIpaRequest();
        request.setEnvironmentCrn(ENV_CRN);
        Credential credential = mock(Credential.class);
        Stack stack = new Stack();
        Image image = mock(Image.class);
        when(image.getOsType()).thenReturn(OsType.RHEL9.getOsType());
        when(crnService.getUserCrn()).thenReturn(USER_CRN);
        when(credentialService.getCredentialByEnvCrn(ENV_CRN)).thenReturn(credential);
        when(stackConverter.convert(eq(request), any(), eq(ACCOUNT_ID), any(), eq(USER_CRN), any())).thenReturn(stack);
        when(imageService.fetchImageWrapperAndName(eq(stack), any())).thenReturn(Pair.of(ImageWrapper.ofFreeipaImage(image, "catalogUrl"), "imageName"));
        doThrow(new BadRequestException("RSA public key is 2047 bits, at least 2048 bits are required"))
                .when(sshPublicKeyValidationService).validateForCreation(stack, OsType.RHEL9);

        assertThatThrownBy(() -> underTest.launchFreeIpa(request, ACCOUNT_ID))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("RSA public key is 2047 bits, at least 2048 bits are required");

        verifyNoInteractions(transactionService, stackService, flowManager);
    }

    @Test
    void launchFreeIpaCarriesSerializedScheduleOntoTheProvisionTriggerEvent() throws Exception {
        CreateFreeIpaRequest request = new CreateFreeIpaRequest();
        request.setEnvironmentCrn(ENV_CRN);
        request.setMaintenanceWindowSchedule(weeklySchedule());
        Stack stack = prepareLaunchMocks(request);
        when(transactionService.required(any(Supplier.class)))
                .thenReturn(Triple.of(stack, mock(ImageEntity.class), mock(FreeIpa.class)));

        underTest.launchFreeIpa(request, ACCOUNT_ID);

        ArgumentCaptor<ProvisionTriggerEvent> captor = ArgumentCaptor.forClass(ProvisionTriggerEvent.class);
        verify(flowManager).notify(eq(FlowChainTriggers.PROVISION_TRIGGER_EVENT), captor.capture());
        String carried = captor.getValue().getMaintenanceWindowSchedule();
        assertThat(carried).isEqualTo(new Json(request.getMaintenanceWindowSchedule()).getValue());
        FreeIpaMaintenanceWindowScheduleRequest roundTripped = new Json(carried).getUnchecked(FreeIpaMaintenanceWindowScheduleRequest.class);
        assertThat(roundTripped.getRecurrenceKind()).isEqualTo("WEEKLY");
        assertThat(roundTripped.getDayOfWeek()).isEqualTo("SUNDAY");
        assertThat(roundTripped.getDurationMinutes()).isEqualTo(120);
    }

    private static FreeIpaMaintenanceWindowScheduleRequest weeklySchedule() {
        FreeIpaMaintenanceWindowScheduleRequest schedule = new FreeIpaMaintenanceWindowScheduleRequest();
        schedule.setName("weekly-window");
        schedule.setRecurrenceKind("WEEKLY");
        schedule.setTimezone("America/Los_Angeles");
        schedule.setDurationMinutes(120);
        schedule.setStartLocalTime("02:00");
        schedule.setDayOfWeek("SUNDAY");
        return schedule;
    }

    @Test
    void launchFreeIpaLeavesScheduleNullOnTriggerWhenNoneRequested() throws Exception {
        CreateFreeIpaRequest request = new CreateFreeIpaRequest();
        request.setEnvironmentCrn(ENV_CRN);
        Stack stack = prepareLaunchMocks(request);
        when(transactionService.required(any(Supplier.class)))
                .thenReturn(Triple.of(stack, mock(ImageEntity.class), mock(FreeIpa.class)));

        underTest.launchFreeIpa(request, ACCOUNT_ID);

        ArgumentCaptor<ProvisionTriggerEvent> captor = ArgumentCaptor.forClass(ProvisionTriggerEvent.class);
        verify(flowManager).notify(eq(FlowChainTriggers.PROVISION_TRIGGER_EVENT), captor.capture());
        assertThat(captor.getValue().getMaintenanceWindowSchedule()).isNull();
    }

    private Stack prepareLaunchMocks(CreateFreeIpaRequest request) {
        Credential credential = mock(Credential.class);
        Stack stack = new Stack();
        stack.setId(1L);
        stack.setResourceCrn("crn:cdp:freeipa:us-west-1:" + ACCOUNT_ID + ":freeipa:fipa-1");
        stack.setName("name");
        stack.setArchitecture(Architecture.X86_64);
        Image image = mock(Image.class);
        when(image.getOsType()).thenReturn(OsType.RHEL8.getOsType());
        when(crnService.getUserCrn()).thenReturn(USER_CRN);
        when(credentialService.getCredentialByEnvCrn(ENV_CRN)).thenReturn(credential);
        when(stackConverter.convert(eq(request), any(), eq(ACCOUNT_ID), any(), eq(USER_CRN), any())).thenReturn(stack);
        when(imageService.fetchImageWrapperAndName(eq(stack), any()))
                .thenReturn(Pair.of(ImageWrapper.ofFreeipaImage(image, "catalogUrl"), "imageName"));
        when(freeIpaRecommendationService.validateCustomInstanceType(eq(stack), eq(credential))).thenReturn(Optional.empty());
        return stack;
    }
}
