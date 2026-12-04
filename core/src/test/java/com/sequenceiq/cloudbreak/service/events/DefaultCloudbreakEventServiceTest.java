package com.sequenceiq.cloudbreak.service.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Collection;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import com.sequenceiq.cloudbreak.api.endpoint.v4.common.Status;
import com.sequenceiq.cloudbreak.cluster.util.RoleStderrSuffix;
import com.sequenceiq.cloudbreak.converter.v4.stacks.StackToStackV4ResponseConverter;
import com.sequenceiq.cloudbreak.dto.StackDto;
import com.sequenceiq.cloudbreak.dto.StackDtoDelegate;
import com.sequenceiq.cloudbreak.event.ResourceEvent;
import com.sequenceiq.cloudbreak.eventbus.ErrorHandlerAwareReactorEventFactory;
import com.sequenceiq.cloudbreak.eventbus.Event;
import com.sequenceiq.cloudbreak.eventbus.EventBus;
import com.sequenceiq.cloudbreak.message.CloudbreakMessagesService;
import com.sequenceiq.cloudbreak.service.stack.StackDtoService;
import com.sequenceiq.cloudbreak.structuredevent.BaseLegacyStructuredFlowEventFactory;
import com.sequenceiq.cloudbreak.structuredevent.event.StructuredNotificationEvent;

@ExtendWith(MockitoExtension.class)
class DefaultCloudbreakEventServiceTest {

    private static final Long STACK_ID = 1L;

    private static final String INSTANCE_GROUP_NAME = "master";

    @Mock
    private StackDtoDelegate stack;

    @Mock
    private StackDto stackDto;

    @Mock
    private StackDtoService stackDtoService;

    @Mock
    private CloudbreakMessagesService messagesService;

    @Mock
    private BaseLegacyStructuredFlowEventFactory baseLegacyStructuredFlowEventFactory;

    @Mock
    private StackToStackV4ResponseConverter stackV4ResponseConverter;

    @Mock
    private ErrorHandlerAwareReactorEventFactory eventFactory;

    @Mock
    private EventBus reactor;

    @InjectMocks
    private DefaultCloudbreakEventService underTest;

    @Test
    void emittedEventHasNoStackResponseButIsStillNotifiedWhenStackConversionFails() {
        when(stack.getStatus()).thenReturn(Status.DELETE_COMPLETED);
        when(stackV4ResponseConverter.convert(stack)).thenThrow(new RuntimeException("simulated conversion failure"));
        Event<CloudbreakCompositeEvent> event = new Event<>(null);
        doReturn(event).when(eventFactory).createEvent(any());

        underTest.fireCloudbreakEvent(stack, ResourceEvent.STACK_DELETE_COMPLETED, List.of());

        ArgumentCaptor<CloudbreakCompositeEvent> emitted = ArgumentCaptor.forClass(CloudbreakCompositeEvent.class);
        verify(eventFactory).createEvent(emitted.capture());
        assertThat(emitted.getValue().getStackResponse()).isNull();
        assertThat(emitted.getValue().getResourceEvent()).isEqualTo(ResourceEvent.STACK_DELETE_COMPLETED);
        verify(reactor).notify("CLOUDBREAK_EVENT", event);
    }

    @ParameterizedTest
    @EnumSource(FireMethod.class)
    void roleStderrIsStrippedFromEventWhenUiIsDisabled(FireMethod fireMethod) {
        ReflectionTestUtils.setField(underTest, "roleStderrUiEnabled", false);

        FiredEvent fired = fireFailureEvent(fireMethod, "Cluster start failed." + RoleStderrSuffix.HEADER + "\nhdfs/hdfs-NAMENODE-1:\nAddress already in use");

        assertThat(fired.messageArgs()).containsExactly("Cluster start failed.");
        assertThat(fired.compositeEvent().getResourceEventMessageArgs()).containsExactly("Cluster start failed.");
        verify(baseLegacyStructuredFlowEventFactory)
                .createStructuredNotificationEvent(stackDto, Status.UPDATE_FAILED.name(), "formatted", fireMethod.instanceGroupName());
    }

    @ParameterizedTest
    @EnumSource(FireMethod.class)
    void roleStderrIsKeptInEventWhenUiIsEnabled(FireMethod fireMethod) {
        ReflectionTestUtils.setField(underTest, "roleStderrUiEnabled", true);
        String failure = "Cluster start failed." + RoleStderrSuffix.HEADER + "\nhdfs/hdfs-NAMENODE-1:\nAddress already in use";

        FiredEvent fired = fireFailureEvent(fireMethod, failure);

        assertThat(fired.messageArgs()).containsExactly(failure);
        assertThat(fired.compositeEvent().getResourceEventMessageArgs()).containsExactly(failure);
    }

    @ParameterizedTest(name = "{0} with {1} args")
    @MethodSource("fireMethodsWithoutMessageArgs")
    @SuppressWarnings("unchecked")
    void eventWithoutMessageArgsIsFiredUnchangedWhenUiIsDisabled(FireMethod fireMethod, Collection<String> messageArgs) {
        ReflectionTestUtils.setField(underTest, "roleStderrUiEnabled", false);
        when(messagesService.getMessage(ResourceEvent.CLUSTER_START_FAILED.getMessage())).thenReturn("formatted");

        CloudbreakCompositeEvent compositeEvent = fireEvent(fireMethod, messageArgs);

        assertThat(compositeEvent.getResourceEventMessageArgs()).isSameAs(messageArgs);
        verify(messagesService, never()).getMessage(anyString(), any(Collection.class));
        verify(baseLegacyStructuredFlowEventFactory)
                .createStructuredNotificationEvent(stackDto, Status.UPDATE_FAILED.name(), "formatted", fireMethod.instanceGroupName());
    }

    static Stream<Arguments> fireMethodsWithoutMessageArgs() {
        return Stream.of(FireMethod.values())
                .flatMap(fireMethod -> Stream.of(Arguments.of(fireMethod, null), Arguments.of(fireMethod, List.of())));
    }

    @SuppressWarnings("unchecked")
    private FiredEvent fireFailureEvent(FireMethod fireMethod, String failureMessage) {
        when(messagesService.getMessage(anyString(), any(Collection.class))).thenReturn("formatted");

        CloudbreakCompositeEvent compositeEvent = fireEvent(fireMethod, List.of(failureMessage));

        ArgumentCaptor<Collection<String>> messageArgs = ArgumentCaptor.forClass(Collection.class);
        verify(messagesService).getMessage(eq(ResourceEvent.CLUSTER_START_FAILED.getMessage()), messageArgs.capture());
        return new FiredEvent(messageArgs.getValue(), compositeEvent);
    }

    private CloudbreakCompositeEvent fireEvent(FireMethod fireMethod, Collection<String> messageArgs) {
        if (fireMethod.byStackId()) {
            when(stackDtoService.getByIdWithoutResources(STACK_ID)).thenReturn(stackDto);
        } else {
            when(stackDto.getStatus()).thenReturn(Status.UPDATE_FAILED);
        }
        when(stackV4ResponseConverter.convert(stackDto)).thenThrow(new RuntimeException("simulated conversion failure"));
        when(baseLegacyStructuredFlowEventFactory.createStructuredNotificationEvent(eq(stackDto), anyString(), anyString(), any()))
                .thenReturn(new StructuredNotificationEvent());
        doReturn(new Event<>(null)).when(eventFactory).createEvent(any());

        fireMethod.fire(underTest, stackDto, messageArgs);

        ArgumentCaptor<CloudbreakCompositeEvent> emitted = ArgumentCaptor.forClass(CloudbreakCompositeEvent.class);
        verify(eventFactory).createEvent(emitted.capture());
        return emitted.getValue();
    }

    enum FireMethod {
        BY_STACK(false, null) {
            @Override
            void fire(DefaultCloudbreakEventService service, StackDto stack, Collection<String> messageArgs) {
                service.fireCloudbreakEvent(stack, ResourceEvent.CLUSTER_START_FAILED, messageArgs);
            }
        },
        BY_STACK_ID(true, null) {
            @Override
            void fire(DefaultCloudbreakEventService service, StackDto stack, Collection<String> messageArgs) {
                service.fireCloudbreakEvent(STACK_ID, Status.UPDATE_FAILED.name(), ResourceEvent.CLUSTER_START_FAILED, messageArgs);
            }
        },
        BY_INSTANCE_GROUP(true, INSTANCE_GROUP_NAME) {
            @Override
            void fire(DefaultCloudbreakEventService service, StackDto stack, Collection<String> messageArgs) {
                service.fireCloudbreakInstanceGroupEvent(STACK_ID, Status.UPDATE_FAILED.name(), INSTANCE_GROUP_NAME,
                        ResourceEvent.CLUSTER_START_FAILED, messageArgs);
            }
        };

        private final boolean byStackId;

        private final String instanceGroupName;

        FireMethod(boolean byStackId, String instanceGroupName) {
            this.byStackId = byStackId;
            this.instanceGroupName = instanceGroupName;
        }

        abstract void fire(DefaultCloudbreakEventService service, StackDto stack, Collection<String> messageArgs);

        boolean byStackId() {
            return byStackId;
        }

        String instanceGroupName() {
            return instanceGroupName;
        }
    }

    private record FiredEvent(Collection<String> messageArgs, CloudbreakCompositeEvent compositeEvent) {
    }
}
