package com.sequenceiq.environment.environment.flow.modify.proxy.handler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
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

import com.sequenceiq.cloudbreak.common.event.Selectable;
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
class EnvProxyModificationRevertAssociationHandlerTest {

    private static final String SELECTOR = "selector";

    private static final long ENV_ID = 1L;

    private static final String ENV_CRN = "env-crn";

    private static final String NAME = "name";

    private static final String PROXY_CONFIG_CRN = "proxy-crn";

    private static final String PREVIOUS_PROXY_CONFIG_CRN = "prev-proxy-crn";

    private static final RuntimeException CAUSE = new RuntimeException("cause");

    private static final EnvironmentStatus ENVIRONMENT_STATUS = EnvironmentStatus.PROXY_CONFIG_MODIFICATION_FAILED;

    private static final String HANDLE_FAILED_SELECTOR = EnvProxyModificationStateSelectors.HANDLE_FAILED_MODIFY_PROXY_EVENT.selector();

    @Mock
    private ProxyConfigService proxyConfigService;

    @Mock
    private EnvironmentService environmentService;

    @Mock
    private EventBus eventBus;

    @Mock
    private ProxyConfig previousProxyConfig;

    @InjectMocks
    private EnvProxyModificationRevertAssociationHandler underTest;

    private Event.Headers headers;

    @BeforeEach
    void setUp() {
        headers = new Event.Headers(Map.of("header-key", "header-value"));
        lenient().when(proxyConfigService.getByCrn(PREVIOUS_PROXY_CONFIG_CRN)).thenReturn(previousProxyConfig);
    }

    private EnvProxyModificationFailedEvent createFailedEventWithPreviousProxyCrn(String previousProxyConfigCrn) {
        EnvProxyModificationDefaultEvent defaultEvent = EnvProxyModificationDefaultEvent.builder()
                .withSelector(SELECTOR)
                .withResourceId(ENV_ID)
                .withResourceCrn(ENV_CRN)
                .withResourceName(NAME)
                .withProxyConfigCrn(PROXY_CONFIG_CRN)
                .withPreviousProxyConfigCrn(previousProxyConfigCrn)
                .build();
        return new EnvProxyModificationFailedEvent(defaultEvent, CAUSE, ENVIRONMENT_STATUS);
    }

    @Test
    void revertToPreviousProxy() {
        underTest.accept(new Event<>(headers, createFailedEventWithPreviousProxyCrn(PREVIOUS_PROXY_CONFIG_CRN)));

        verify(environmentService).updateProxyConfig(ENV_ID, previousProxyConfig);
        verifyOnlyHandleFailedEventSent(PREVIOUS_PROXY_CONFIG_CRN);
    }

    @Test
    void revertToNoProxy() {
        underTest.accept(new Event<>(headers, createFailedEventWithPreviousProxyCrn(null)));

        verify(environmentService).updateProxyConfig(ENV_ID, null);
        verifyOnlyHandleFailedEventSent(null);
    }

    @Test
    void updateProxyConfigFailureShouldNotFailHandler() {
        doThrow(new RuntimeException()).when(environmentService).updateProxyConfig(any(), any());
        Event<EnvProxyModificationFailedEvent> wrappedEvent = new Event<>(headers, createFailedEventWithPreviousProxyCrn(PREVIOUS_PROXY_CONFIG_CRN));

        assertThatCode(() -> underTest.accept(wrappedEvent)).doesNotThrowAnyException();

        verifyOnlyHandleFailedEventSent(PREVIOUS_PROXY_CONFIG_CRN);
    }

    @Test
    void defaultFailureEventShouldReturnHandleFailedEvent() {
        Event<EnvProxyModificationFailedEvent> wrappedEvent = new Event<>(headers, createFailedEventWithPreviousProxyCrn(PREVIOUS_PROXY_CONFIG_CRN));

        Selectable result = underTest.defaultFailureEvent(ENV_ID, new RuntimeException("unexpected"), wrappedEvent);

        assertHandleFailedEvent(result, PREVIOUS_PROXY_CONFIG_CRN);
    }

    private void verifyOnlyHandleFailedEventSent(String expectedPreviousProxyCrn) {
        ArgumentCaptor<Event<?>> eventCaptor = ArgumentCaptor.forClass(Event.class);
        verify(eventBus, times(1)).notify(eq(HANDLE_FAILED_SELECTOR), eventCaptor.capture());
        verify(eventBus, times(1)).notify(anyString(), any());
        Event<?> sent = eventCaptor.getValue();
        assertThat(sent.getHeaders()).isEqualTo(headers);
        assertHandleFailedEvent((Selectable) sent.getData(), expectedPreviousProxyCrn);
    }

    private void assertHandleFailedEvent(Selectable result, String expectedPreviousProxyCrn) {
        assertThat(result).isInstanceOf(EnvProxyModificationDefaultEvent.class);
        EnvProxyModificationDefaultEvent payload = (EnvProxyModificationDefaultEvent) result;
        assertThat(payload.selector()).isEqualTo(HANDLE_FAILED_SELECTOR);
        assertThat(payload.getResourceId()).isEqualTo(ENV_ID);
        assertThat(payload.getResourceCrn()).isEqualTo(ENV_CRN);
        assertThat(payload.getResourceName()).isEqualTo(NAME);
        assertThat(payload.getProxyConfigCrn()).isEqualTo(PROXY_CONFIG_CRN);
        assertThat(payload.getPreviousProxyConfigCrn()).isEqualTo(expectedPreviousProxyCrn);
    }

}
