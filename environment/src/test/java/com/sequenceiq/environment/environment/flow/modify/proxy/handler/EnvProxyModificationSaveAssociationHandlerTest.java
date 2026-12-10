package com.sequenceiq.environment.environment.flow.modify.proxy.handler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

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
import com.sequenceiq.environment.environment.service.EnvironmentService;
import com.sequenceiq.environment.proxy.domain.ProxyConfig;
import com.sequenceiq.environment.proxy.service.ProxyConfigService;

@ExtendWith(MockitoExtension.class)
class EnvProxyModificationSaveAssociationHandlerTest {

    private static final String SELECTOR = "selector";

    private static final long ENV_ID = 1L;

    private static final String ENV_CRN = "env-crn";

    private static final String NAME = "name";

    private static final String PROXY_CONFIG_CRN = "proxy-crn";

    private static final String PREV_PROXY_CRN = "prev-proxy-crn";

    private static final String FAILED_SELECTOR = EnvProxyModificationStateSelectors.FAILED_MODIFY_PROXY_EVENT.selector();

    private static final String SUCCESS_SELECTOR = EnvProxyModificationStateSelectors.MODIFY_PROXY_FREEIPA_EVENT.selector();

    @Mock
    private ProxyConfigService proxyConfigService;

    @Mock
    private EnvironmentService environmentService;

    @Mock
    private EventBus eventBus;

    @Mock
    private ProxyConfig proxyConfig;

    @InjectMocks
    private EnvProxyModificationSaveAssociationHandler underTest;

    private Event.Headers headers;

    @BeforeEach
    void setUp() {
        headers = new Event.Headers(Map.of("header-key", "header-value"));
    }

    private Event<EnvProxyModificationDefaultEvent> wrap(String proxyConfigCrn) {
        EnvProxyModificationDefaultEvent event = EnvProxyModificationDefaultEvent.builder()
                .withSelector(SELECTOR)
                .withResourceId(ENV_ID)
                .withResourceCrn(ENV_CRN)
                .withResourceName(NAME)
                .withProxyConfigCrn(proxyConfigCrn)
                .withPreviousProxyConfigCrn(PREV_PROXY_CRN)
                .build();
        return new Event<>(headers, event);
    }

    @Test
    void acceptSuccess() {
        when(proxyConfigService.getByCrn(PROXY_CONFIG_CRN)).thenReturn(proxyConfig);

        underTest.accept(wrap(PROXY_CONFIG_CRN));

        verify(environmentService).updateProxyConfig(ENV_ID, proxyConfig);
        ArgumentCaptor<Event<?>> eventCaptor = ArgumentCaptor.forClass(Event.class);
        verify(eventBus, times(1)).notify(eq(SUCCESS_SELECTOR), eventCaptor.capture());
        verify(eventBus, times(1)).notify(anyString(), any());
        verify(eventBus, never()).notify(eq(FAILED_SELECTOR), any());
        Event<?> sent = eventCaptor.getValue();
        assertThat(sent.getHeaders()).isEqualTo(headers);
        assertThat(sent.getData()).isInstanceOf(EnvProxyModificationDefaultEvent.class);
        EnvProxyModificationDefaultEvent payload = (EnvProxyModificationDefaultEvent) sent.getData();
        assertThat(payload.selector()).isEqualTo(SUCCESS_SELECTOR);
        assertThat(payload.getProxyConfigCrn()).isEqualTo(PROXY_CONFIG_CRN);
        assertThat(payload.getPreviousProxyConfigCrn()).isEqualTo(PREV_PROXY_CRN);
        assertThat(payload.getResourceId()).isEqualTo(ENV_ID);
        assertThat(payload.getResourceCrn()).isEqualTo(ENV_CRN);
        assertThat(payload.getResourceName()).isEqualTo(NAME);
    }

    @Test
    void acceptSuccessWithNoProxy() {
        underTest.accept(wrap(null));

        verify(environmentService).updateProxyConfig(ENV_ID, null);
        verifyNoInteractions(proxyConfigService);
        ArgumentCaptor<Event<?>> eventCaptor = ArgumentCaptor.forClass(Event.class);
        verify(eventBus, times(1)).notify(eq(SUCCESS_SELECTOR), eventCaptor.capture());
        verify(eventBus, times(1)).notify(anyString(), any());
        EnvProxyModificationDefaultEvent payload = (EnvProxyModificationDefaultEvent) eventCaptor.getValue().getData();
        assertThat(payload.getProxyConfigCrn()).isNull();
        assertThat(payload.getPreviousProxyConfigCrn()).isEqualTo(PREV_PROXY_CRN);
    }

    @Test
    void acceptFailure() {
        RuntimeException cause = new RuntimeException("cause");
        when(proxyConfigService.getByCrn(PROXY_CONFIG_CRN)).thenReturn(proxyConfig);
        doThrow(cause).when(environmentService).updateProxyConfig(any(), any());

        underTest.accept(wrap(PROXY_CONFIG_CRN));

        verify(environmentService).updateProxyConfig(ENV_ID, proxyConfig);
        ArgumentCaptor<Event<?>> eventCaptor = ArgumentCaptor.forClass(Event.class);
        verify(eventBus, times(1)).notify(eq(FAILED_SELECTOR), eventCaptor.capture());
        verify(eventBus, times(1)).notify(anyString(), any());
        verify(eventBus, never()).notify(eq(SUCCESS_SELECTOR), any());
        Event<?> sent = eventCaptor.getValue();
        assertThat(sent.getHeaders()).isEqualTo(headers);
        assertThat(sent.getData()).isInstanceOf(EnvProxyModificationFailedEvent.class);
        EnvProxyModificationFailedEvent payload = (EnvProxyModificationFailedEvent) sent.getData();
        assertThat(payload.getEnvironmentStatus()).isEqualTo(EnvironmentStatus.PROXY_CONFIG_MODIFICATION_FAILED);
        assertThat(payload.getException()).isSameAs(cause);
        assertThat(payload.getProxyConfigCrn()).isEqualTo(PROXY_CONFIG_CRN);
        assertThat(payload.getPreviousProxyConfigCrn()).isEqualTo(PREV_PROXY_CRN);
        assertThat(payload.getResourceId()).isEqualTo(ENV_ID);
    }

}
