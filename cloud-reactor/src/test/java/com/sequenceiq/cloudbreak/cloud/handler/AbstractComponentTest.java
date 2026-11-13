package com.sequenceiq.cloudbreak.cloud.handler;

import jakarta.inject.Inject;

import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import com.sequenceiq.cloudbreak.cloud.event.CloudPlatformRequest;
import com.sequenceiq.cloudbreak.cloud.handler.testcontext.TestApplicationContext;
import com.sequenceiq.cloudbreak.eventbus.Event;
import com.sequenceiq.cloudbreak.eventbus.EventBus;
import com.sequenceiq.flow.core.ApplicationFlowInformation;
import com.sequenceiq.flow.core.FlowRegister;
import com.sequenceiq.flow.service.FlowNameFormatService;
import com.sequenceiq.flow.service.flowlog.FlowLogDBService;

import io.micrometer.core.instrument.MeterRegistry;

@ExtendWith(SpringExtension.class)
@SpringBootTest(classes = TestApplicationContext.class,
        properties = "spring.main.allow-bean-definition-overriding=true")
public abstract class AbstractComponentTest<T> {
    @MockitoBean
    private ApplicationFlowInformation applicationFlowInformation;

    @MockitoBean
    private FlowRegister flowRegister;

    @MockitoBean
    private FlowNameFormatService flowNameFormatService;

    @MockitoBean
    private FlowLogDBService flowLogDBService;

    @MockitoBean
    private MeterRegistry meterRegistry;

    @Inject
    private EventBus eb;

    @Inject
    private ParameterGenerator g;

    protected T sendCloudRequest() {
        CloudPlatformRequest<T> request = getRequest();
        return sendCloudRequest(request);
    }

    protected T sendCloudRequest(CloudPlatformRequest<T> request) {
        eb.notify(getTopicName(), Event.wrap(request));
        try {
            return request.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException(e);
        }
    }

    protected abstract String getTopicName();

    protected abstract CloudPlatformRequest<T> getRequest();

    protected ParameterGenerator g() {
        return g;
    }

}
