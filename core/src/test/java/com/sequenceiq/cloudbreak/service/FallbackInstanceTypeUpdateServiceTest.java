package com.sequenceiq.cloudbreak.service;

import static com.sequenceiq.cloudbreak.event.ResourceEvent.STACK_FALLBACK_INSTANCE_TYPES_UPDATED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.cloudbreak.api.endpoint.v4.common.StackType;
import com.sequenceiq.cloudbreak.api.endpoint.v4.common.Status;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.request.UpdateFallbackInstanceTypesV4Request;
import com.sequenceiq.cloudbreak.auth.altus.EntitlementService;
import com.sequenceiq.cloudbreak.common.exception.BadRequestException;
import com.sequenceiq.cloudbreak.common.json.Json;
import com.sequenceiq.cloudbreak.domain.Template;
import com.sequenceiq.cloudbreak.domain.stack.Stack;
import com.sequenceiq.cloudbreak.domain.stack.StackStatus;
import com.sequenceiq.cloudbreak.domain.stack.instance.InstanceGroup;
import com.sequenceiq.cloudbreak.service.template.TemplateService;
import com.sequenceiq.cloudbreak.structuredevent.event.CloudbreakEventService;
import com.sequenceiq.cloudbreak.workspace.model.Tenant;
import com.sequenceiq.cloudbreak.workspace.model.Workspace;
import com.sequenceiq.common.model.Architecture;
import com.sequenceiq.flow.core.FlowLogService;

@ExtendWith(MockitoExtension.class)
class FallbackInstanceTypeUpdateServiceTest {

    private static final String ACCOUNT_ID = "accountId";

    private static final String RESOURCE_CRN = "crn:cdp:datahub:us-west-1:" + ACCOUNT_ID + ":cluster:b30acd9c-ef27-4ef5-9adf-205e87bd61f6";

    private static final Long STACK_ID = 1L;

    private static final Long TEMPLATE_ID = 2L;

    private static final String GROUP = "compute";

    @Mock
    private VerticalScalingValidatorService verticalScalingValidatorService;

    @Mock
    private EntitlementService entitlementService;

    @Mock
    private FlowLogService flowLogService;

    @Mock
    private TemplateService templateService;

    @Mock
    private CloudbreakEventService cloudbreakEventService;

    @InjectMocks
    private FallbackInstanceTypeUpdateService underTest;

    private Stack stack;

    private InstanceGroup instanceGroup;

    private Template template;

    @BeforeEach
    void setUp() {
        template = new Template();
        template.setId(TEMPLATE_ID);
        template.setInstanceType("m5.xlarge");
        template.setFallbackInstanceTypes(new Json(List.of("m5.2xlarge")));
        instanceGroup = new InstanceGroup();
        instanceGroup.setGroupName(GROUP);
        instanceGroup.setTemplate(template);
        stack = new Stack();
        stack.setId(STACK_ID);
        stack.setName("stack");
        stack.setResourceCrn(RESOURCE_CRN);
        stack.setType(StackType.WORKLOAD);
        stack.setArchitecture(Architecture.X86_64);
        stack.setPlatformVariant("AWS_NATIVE");
        stack.setCloudPlatform("AWS");
        stack.setInstanceGroups(Set.of(instanceGroup));
        Workspace workspace = new Workspace();
        workspace.setTenant(new Tenant());
        stack.setWorkspace(workspace);
    }

    @Test
    void testNullFallbacksClearTheListWithoutValidation() {
        mockTemplateLookup();

        underTest.updateFallbackInstanceTypes(stack, request(null));

        assertSavedFallbacks(List.of());
        verifyNoInteractions(entitlementService);
        verify(verticalScalingValidatorService, never()).validateFallbackInstanceTypes(any(), any(), any());
        verify(cloudbreakEventService).fireCloudbreakInstanceGroupEvent(eq(STACK_ID), eq("UNKNOWN"), eq(GROUP), eq(STACK_FALLBACK_INSTANCE_TYPES_UPDATED),
                eq(List.of(GROUP, "m5.2xlarge", "")));
    }

    @Test
    void testEmptyFallbacksClearTheListWithoutValidation() {
        mockTemplateLookup();

        underTest.updateFallbackInstanceTypes(stack, request(List.of()));

        assertSavedFallbacks(List.of());
        verifyNoInteractions(entitlementService);
        verify(verticalScalingValidatorService, never()).validateFallbackInstanceTypes(any(), any(), any());
    }

    @Test
    void testClearingAlreadyEmptyFallbacksDoesNothing() {
        mockTemplateLookup();
        template.setFallbackInstanceTypes(new Json(List.of()));

        underTest.updateFallbackInstanceTypes(stack, request(null));

        verifyNothingSaved();
    }

    @Test
    void testSameFallbacksAsTheCurrentOnesDoNothing() {
        mockTemplateLookup();
        when(entitlementService.isFallbackInstanceTypeEnabled(ACCOUNT_ID)).thenReturn(true);
        when(verticalScalingValidatorService.validateFallbackInstanceTypes(stack, instanceGroup, List.of("M5.2XLARGE"))).thenReturn(List.of("m5.2xlarge"));
        mockDistroxEnabledInstanceTypes("m5.2xlarge");

        underTest.updateFallbackInstanceTypes(stack, request(List.of("M5.2XLARGE")));

        verifyNothingSaved();
    }

    @Test
    void testReorderedFallbacksAreSaved() {
        mockTemplateLookup();
        template.setFallbackInstanceTypes(new Json(List.of("m5.2xlarge", "m5.4xlarge")));
        when(entitlementService.isFallbackInstanceTypeEnabled(ACCOUNT_ID)).thenReturn(true);
        List<String> reorderedFallbacks = List.of("m5.4xlarge", "m5.2xlarge");
        when(verticalScalingValidatorService.validateFallbackInstanceTypes(stack, instanceGroup, reorderedFallbacks)).thenReturn(reorderedFallbacks);
        mockDistroxEnabledInstanceTypes("m5.2xlarge", "m5.4xlarge");

        underTest.updateFallbackInstanceTypes(stack, request(reorderedFallbacks));

        assertSavedFallbacks(reorderedFallbacks);
    }

    @Test
    void testCompatibleFallbacksAreSavedAfterRemovingDuplicatesAndTheInstanceType() {
        mockTemplateLookup();
        stack.setStackStatus(new StackStatus(stack, Status.AVAILABLE, "", null));
        when(entitlementService.isFallbackInstanceTypeEnabled(ACCOUNT_ID)).thenReturn(true);
        List<String> expectedFallbacks = List.of("m5.4xlarge", "m5.8xlarge");
        when(verticalScalingValidatorService.validateFallbackInstanceTypes(stack, instanceGroup, expectedFallbacks)).thenReturn(expectedFallbacks);
        mockDistroxEnabledInstanceTypes("m5.4xlarge", "m5.8xlarge");

        underTest.updateFallbackInstanceTypes(stack, request(List.of("m5.4xlarge", "m5.xlarge", " m5.8xlarge ", "m5.4xlarge")));

        assertSavedFallbacks(expectedFallbacks);
        verify(cloudbreakEventService).fireCloudbreakInstanceGroupEvent(STACK_ID, "AVAILABLE", GROUP, STACK_FALLBACK_INSTANCE_TYPES_UPDATED,
                List.of(GROUP, "m5.2xlarge", "m5.4xlarge, m5.8xlarge"));
    }

    @Test
    void testFallbacksAreDeduplicatedIgnoringCaseAndCheckedAndSavedWithProviderCasing() {
        mockTemplateLookup();
        template.setInstanceType("Standard_D8s_v5");
        when(entitlementService.isFallbackInstanceTypeEnabled(ACCOUNT_ID)).thenReturn(true);
        when(verticalScalingValidatorService.validateFallbackInstanceTypes(stack, instanceGroup, List.of("standard_d16s_v5")))
                .thenReturn(List.of("Standard_D16s_v5"));
        mockDistroxEnabledInstanceTypes("Standard_D16s_v5");

        underTest.updateFallbackInstanceTypes(stack, request(List.of("standard_d8s_v5", "standard_d16s_v5", "STANDARD_D16S_V5")));

        assertSavedFallbacks(List.of("Standard_D16s_v5"));
        verify(entitlementService, never()).enableDistroxInstanceTypesEnabled(any());
    }

    @Test
    void testFallbacksEqualToTheInstanceTypeClearTheListWithoutValidation() {
        mockTemplateLookup();

        underTest.updateFallbackInstanceTypes(stack, request(List.of("m5.xlarge", "M5.XLARGE")));

        assertSavedFallbacks(List.of());
        verifyNoInteractions(entitlementService);
        verify(verticalScalingValidatorService, never()).validateFallbackInstanceTypes(any(), any(), any());
    }

    @Test
    void testIncompatibleFallbacksAreRejectedAndNothingIsSaved() {
        mockTemplateLookup();
        when(entitlementService.isFallbackInstanceTypeEnabled(ACCOUNT_ID)).thenReturn(true);
        doThrow(new BadRequestException("incompatible")).when(verticalScalingValidatorService)
                .validateFallbackInstanceTypes(stack, instanceGroup, List.of("m5.4xlarge"));

        BadRequestException exception = assertThrows(BadRequestException.class,
                () -> underTest.updateFallbackInstanceTypes(stack, request(List.of("m5.4xlarge"))));

        assertEquals("incompatible", exception.getMessage());
        verifyNothingSaved();
    }

    @Test
    void testFallbacksNotEnabledForDataHubAreRejected() {
        mockTemplateLookup();
        when(entitlementService.isFallbackInstanceTypeEnabled(ACCOUNT_ID)).thenReturn(true);
        List<String> fallbacks = List.of("m5.4xlarge", "x1.32xlarge");
        when(verticalScalingValidatorService.validateFallbackInstanceTypes(stack, instanceGroup, fallbacks)).thenReturn(fallbacks);
        mockDistroxEnabledInstanceTypes("m5.4xlarge");
        when(entitlementService.enableDistroxInstanceTypesEnabled(ACCOUNT_ID)).thenReturn(false);

        BadRequestException exception = assertThrows(BadRequestException.class,
                () -> underTest.updateFallbackInstanceTypes(stack, request(fallbacks)));

        assertEquals("The following fallback instance type(s) are not enabled for Data Hub clusters: x1.32xlarge.", exception.getMessage());
        verifyNothingSaved();
    }

    @Test
    void testFallbacksNotEnabledForDataHubAreSavedWithEntitlement() {
        mockTemplateLookup();
        when(entitlementService.isFallbackInstanceTypeEnabled(ACCOUNT_ID)).thenReturn(true);
        List<String> fallbacks = List.of("m5.4xlarge", "x1.32xlarge");
        when(verticalScalingValidatorService.validateFallbackInstanceTypes(stack, instanceGroup, fallbacks)).thenReturn(fallbacks);
        mockDistroxEnabledInstanceTypes("m5.4xlarge");
        when(entitlementService.enableDistroxInstanceTypesEnabled(ACCOUNT_ID)).thenReturn(true);

        underTest.updateFallbackInstanceTypes(stack, request(fallbacks));

        assertSavedFallbacks(fallbacks);
    }

    @Test
    void testDistroxEnabledInstanceTypesAreNotCheckedForDataLake() {
        mockTemplateLookup();
        stack.setType(StackType.DATALAKE);
        when(entitlementService.isFallbackInstanceTypeEnabled(ACCOUNT_ID)).thenReturn(true);
        when(verticalScalingValidatorService.validateFallbackInstanceTypes(stack, instanceGroup, List.of("m5.4xlarge"))).thenReturn(List.of("m5.4xlarge"));

        underTest.updateFallbackInstanceTypes(stack, request(List.of("m5.4xlarge")));

        verify(verticalScalingValidatorService, never()).getDistroxEnabledInstanceTypes(any(), any(), any());
        verify(entitlementService, never()).enableDistroxInstanceTypesEnabled(any());
        assertSavedFallbacks(List.of("m5.4xlarge"));
    }

    @Test
    void testFallbacksAreRejectedWithoutEntitlement() {
        mockTemplateLookup();
        when(entitlementService.isFallbackInstanceTypeEnabled(ACCOUNT_ID)).thenReturn(false);

        BadRequestException exception = assertThrows(BadRequestException.class,
                () -> underTest.updateFallbackInstanceTypes(stack, request(List.of("m5.4xlarge"))));

        assertEquals("Fallback instance types are not enabled for this account.", exception.getMessage());
        verify(verticalScalingValidatorService, never()).validateFallbackInstanceTypes(any(), any(), any());
        verifyNothingSaved();
    }

    @Test
    void testBlankFallbackIsRejected() {
        mockTemplateLookup();

        BadRequestException exception = assertThrows(BadRequestException.class,
                () -> underTest.updateFallbackInstanceTypes(stack, request(Arrays.asList("m5.4xlarge", " "))));

        assertEquals("The fallback instance types must not contain empty values.", exception.getMessage());
        verifyNothingSaved();
    }

    @Test
    void testUnknownGroupIsRejected() {
        BadRequestException groupNotFound = new BadRequestException("Define a group which exists in Cluster. It can be [compute].");
        when(verticalScalingValidatorService.getInstanceGroup(stack, "unknown")).thenThrow(groupNotFound);
        UpdateFallbackInstanceTypesV4Request request = request(List.of());
        request.setGroup("unknown");

        BadRequestException exception = assertThrows(BadRequestException.class, () -> underTest.updateFallbackInstanceTypes(stack, request));

        assertEquals(groupNotFound, exception);
        verifyNoInteractions(flowLogService, templateService, cloudbreakEventService);
    }

    @Test
    void testRejectedWhileAnotherFlowIsRunning() {
        when(verticalScalingValidatorService.getInstanceGroup(stack, GROUP)).thenReturn(instanceGroup);
        when(flowLogService.isOtherFlowRunning(STACK_ID)).thenReturn(true);

        BadRequestException exception = assertThrows(BadRequestException.class, () -> underTest.updateFallbackInstanceTypes(stack, request(List.of())));

        assertEquals("Operation is running for stack 'stack'. Please try again later.", exception.getMessage());
        verifyNoInteractions(templateService, cloudbreakEventService);
    }

    private void mockTemplateLookup() {
        when(verticalScalingValidatorService.getInstanceGroup(stack, GROUP)).thenReturn(instanceGroup);
        when(flowLogService.isOtherFlowRunning(STACK_ID)).thenReturn(false);
        when(templateService.get(TEMPLATE_ID)).thenReturn(template);
    }

    private void mockDistroxEnabledInstanceTypes(String... instanceTypes) {
        when(verticalScalingValidatorService.getDistroxEnabledInstanceTypes(Architecture.X86_64, "AWS_NATIVE", "AWS")).thenReturn(Set.of(instanceTypes));
    }

    private UpdateFallbackInstanceTypesV4Request request(List<String> fallbackInstanceTypes) {
        UpdateFallbackInstanceTypesV4Request request = new UpdateFallbackInstanceTypesV4Request();
        request.setGroup(GROUP);
        request.setFallbackInstanceTypes(fallbackInstanceTypes);
        return request;
    }

    private void assertSavedFallbacks(List<String> expectedFallbacks) {
        ArgumentCaptor<Template> templateCaptor = ArgumentCaptor.forClass(Template.class);
        verify(templateService).savePure(templateCaptor.capture());
        assertEquals(expectedFallbacks, templateCaptor.getValue().getFallbackInstanceTypesAsList());
    }

    private void verifyNothingSaved() {
        verify(templateService, never()).savePure(any());
        verifyNoInteractions(cloudbreakEventService);
    }
}
