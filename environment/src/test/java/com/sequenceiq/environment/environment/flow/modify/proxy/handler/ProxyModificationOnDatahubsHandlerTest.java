package com.sequenceiq.environment.environment.flow.modify.proxy.handler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.cloudbreak.eventbus.Event;
import com.sequenceiq.cloudbreak.eventbus.EventBus;
import com.sequenceiq.environment.environment.EnvironmentStatus;
import com.sequenceiq.environment.environment.flow.modify.proxy.event.EnvProxyModificationDefaultEvent;
import com.sequenceiq.environment.environment.flow.modify.proxy.event.EnvProxyModificationFailedEvent;
import com.sequenceiq.environment.environment.flow.modify.proxy.event.EnvProxyModificationStateSelectors;
import com.sequenceiq.environment.environment.service.datahub.DatahubModifyProxyConfigPollerService;

@ExtendWith(MockitoExtension.class)
class ProxyModificationOnDatahubsHandlerTest {

    private static final String SELECTOR = "selector";

    private static final long ENV_ID = 1L;

    private static final String ENV_CRN = "env-crn";

    private static final String NAME = "name";

    private static final String PROXY_CRN = "proxy-crn";

    private static final String PREV_PROXY_CRN = "prev-proxy-crn";

    private static final String FAILED_SELECTOR = EnvProxyModificationStateSelectors.FAILED_MODIFY_PROXY_EVENT.selector();

    private static final String SUCCESS_SELECTOR = EnvProxyModificationStateSelectors.FINISH_MODIFY_PROXY_EVENT.selector();

    @Mock
    private DatahubModifyProxyConfigPollerService datahubModifyProxyConfigPollerService;

    @Mock
    private EventBus eventBus;

    @InjectMocks
    private ProxyModificationOnDatahubsHandler underTest;

    private EnvProxyModificationDefaultEvent event;

    private Event<EnvProxyModificationDefaultEvent> wrappedEvent;

    @BeforeEach
    void setUp() {
        event = EnvProxyModificationDefaultEvent.builder()
                .withSelector(SELECTOR)
                .withResourceId(ENV_ID)
                .withResourceCrn(ENV_CRN)
                .withResourceName(NAME)
                .withProxyConfigCrn(PROXY_CRN)
                .withPreviousProxyConfigCrn(PREV_PROXY_CRN)
                .build();
        wrappedEvent = new Event<>(new Event.Headers(Map.of("header-key", "header-value")), event);
    }

    @Test
    void success() {
        underTest.accept(wrappedEvent);

        verify(datahubModifyProxyConfigPollerService).modifyProxyOnAttachedDatahubs(ENV_ID, ENV_CRN, PREV_PROXY_CRN);
        ArgumentCaptor<Event<?>> eventCaptor = ArgumentCaptor.forClass(Event.class);
        verify(eventBus, times(1)).notify(eq(SUCCESS_SELECTOR), eventCaptor.capture());
        verify(eventBus, times(1)).notify(anyString(), any());
        verify(eventBus, never()).notify(eq(FAILED_SELECTOR), any());
        Event<?> sent = eventCaptor.getValue();
        assertThat(sent.getHeaders()).isEqualTo(wrappedEvent.getHeaders());
        assertThat(sent.getData()).isInstanceOf(EnvProxyModificationDefaultEvent.class);
        EnvProxyModificationDefaultEvent payload = (EnvProxyModificationDefaultEvent) sent.getData();
        assertThat(payload.selector()).isEqualTo(SUCCESS_SELECTOR);
        assertThat(payload.getProxyConfigCrn()).isEqualTo(PROXY_CRN);
        assertThat(payload.getPreviousProxyConfigCrn()).isEqualTo(PREV_PROXY_CRN);
        assertThat(payload.getResourceId()).isEqualTo(ENV_ID);
        assertThat(payload.getResourceCrn()).isEqualTo(ENV_CRN);
        assertThat(payload.getResourceName()).isEqualTo(NAME);
    }

    @Test
    void failure() {
        RuntimeException cause = new RuntimeException("cause");
        doThrow(cause).when(datahubModifyProxyConfigPollerService).modifyProxyOnAttachedDatahubs(ENV_ID, ENV_CRN, PREV_PROXY_CRN);

        underTest.accept(wrappedEvent);

        ArgumentCaptor<Event<?>> eventCaptor = ArgumentCaptor.forClass(Event.class);
        verify(eventBus, times(1)).notify(eq(FAILED_SELECTOR), eventCaptor.capture());
        verify(eventBus, times(1)).notify(anyString(), any());
        verify(eventBus, never()).notify(eq(SUCCESS_SELECTOR), any());
        Event<?> sent = eventCaptor.getValue();
        assertThat(sent.getHeaders()).isEqualTo(wrappedEvent.getHeaders());
        assertThat(sent.getData()).isInstanceOf(EnvProxyModificationFailedEvent.class);
        EnvProxyModificationFailedEvent payload = (EnvProxyModificationFailedEvent) sent.getData();
        assertThat(payload.getEnvironmentStatus()).isEqualTo(EnvironmentStatus.PROXY_CONFIG_MODIFICATION_ON_DATAHUBS_FAILED);
        assertThat(payload.getException()).isSameAs(cause);
        assertThat(payload.getProxyConfigCrn()).isEqualTo(PROXY_CRN);
        assertThat(payload.getPreviousProxyConfigCrn()).isEqualTo(PREV_PROXY_CRN);
        assertThat(payload.getResourceId()).isEqualTo(ENV_ID);
    }

}
