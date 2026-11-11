package com.sequenceiq.cloudbreak.core.flow2.cluster.verticalscale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.request.StackVerticalScaleV4Request;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.request.instancegroup.template.InstanceTemplateV4Request;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.request.instancegroup.template.volume.RootVolumeV4Request;
import com.sequenceiq.cloudbreak.common.json.Json;
import com.sequenceiq.cloudbreak.core.flow2.stack.CloudbreakFlowMessageService;
import com.sequenceiq.cloudbreak.domain.Template;
import com.sequenceiq.cloudbreak.domain.stack.Stack;
import com.sequenceiq.cloudbreak.domain.stack.instance.InstanceGroup;
import com.sequenceiq.cloudbreak.service.cluster.ClusterService;
import com.sequenceiq.cloudbreak.service.stack.InstanceGroupService;
import com.sequenceiq.cloudbreak.service.stack.InstanceMetaDataService;
import com.sequenceiq.cloudbreak.service.stack.StackService;
import com.sequenceiq.cloudbreak.service.template.TemplateService;

@ExtendWith(MockitoExtension.class)
class CoreVerticalScaleServiceTest {

    private static final Long STACK_ID = 1L;

    private static final Long TEMPLATE_ID = 2L;

    private static final String GROUP = "compute";

    private static final String CURRENT_INSTANCE_TYPE = "m5.xlarge";

    private static final List<String> CURRENT_FALLBACKS = List.of("m5.2xlarge");

    @Mock
    private ClusterService clusterService;

    @Mock
    private InstanceGroupService instanceGroupService;

    @Mock
    private TemplateService templateService;

    @Mock
    private CloudbreakFlowMessageService flowMessageService;

    @Mock
    private StackService stackService;

    @Mock
    private InstanceMetaDataService instanceMetaDataService;

    @InjectMocks
    private CoreVerticalScaleService underTest;

    private Template template;

    @BeforeEach
    void setUp() {
        template = new Template();
        template.setId(TEMPLATE_ID);
        template.setInstanceType(CURRENT_INSTANCE_TYPE);
        template.setFallbackInstanceTypes(new Json(CURRENT_FALLBACKS));
        template.setVolumeTemplates(Set.of());
        InstanceGroup instanceGroup = new InstanceGroup();
        instanceGroup.setGroupName(GROUP);
        instanceGroup.setTemplate(template);
        instanceGroup.setInstanceMetaData(Set.of());
        when(stackService.getById(STACK_ID)).thenReturn(new Stack());
        when(instanceGroupService.getInstanceGroupWithTemplateAndInstancesByGroupNameInStack(STACK_ID, GROUP)).thenReturn(Optional.of(instanceGroup));
        when(templateService.get(TEMPLATE_ID)).thenReturn(template);
    }

    static Stream<Arguments> fallbackScenarios() {
        return Stream.of(
                Arguments.of("different instance type, no fallbacks", "m5.4xlarge", null, List.of()),
                Arguments.of("different instance type, empty fallbacks", "m5.4xlarge", List.of(), List.of()),
                Arguments.of("different instance type, new fallbacks", "m5.4xlarge", List.of("m5.8xlarge"), List.of("m5.8xlarge")),
                Arguments.of("same instance type, no fallbacks", CURRENT_INSTANCE_TYPE, null, CURRENT_FALLBACKS),
                Arguments.of("same instance type in other case, no fallbacks", "M5.XLARGE", null, CURRENT_FALLBACKS),
                Arguments.of("same instance type, empty fallbacks", CURRENT_INSTANCE_TYPE, List.of(), List.of()),
                Arguments.of("same instance type, new fallbacks", CURRENT_INSTANCE_TYPE, List.of("m5.8xlarge"), List.of("m5.8xlarge")),
                Arguments.of("no instance type (root volume update), no fallbacks", null, null, CURRENT_FALLBACKS)
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("fallbackScenarios")
    void testUpdateTemplateWithVerticalScaleInformationFallbackInstanceTypes(String scenario, String requestedInstanceType,
            List<String> requestedFallbacks, List<String> expectedFallbacks) {
        InstanceTemplateV4Request requestedTemplate = new InstanceTemplateV4Request();
        requestedTemplate.setInstanceType(requestedInstanceType);
        requestedTemplate.setFallbackInstanceTypes(requestedFallbacks);
        if (requestedInstanceType == null) {
            RootVolumeV4Request rootVolume = new RootVolumeV4Request();
            rootVolume.setSize(200);
            requestedTemplate.setRootVolume(rootVolume);
        }
        StackVerticalScaleV4Request request = new StackVerticalScaleV4Request();
        request.setGroup(GROUP);
        request.setTemplate(requestedTemplate);

        underTest.updateTemplateWithVerticalScaleInformation(STACK_ID, request, 0, 0, null);

        verify(templateService).savePure(template);
        assertEquals(expectedFallbacks, template.getFallbackInstanceTypesAsList());
        assertEquals(requestedInstanceType == null ? CURRENT_INSTANCE_TYPE : requestedInstanceType, template.getInstanceType());
    }
}
