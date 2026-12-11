package com.sequenceiq.it.cloudbreak.context;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import com.sequenceiq.it.cloudbreak.actor.CloudbreakUser;
import com.sequenceiq.it.cloudbreak.await.Await;
import com.sequenceiq.it.cloudbreak.dto.CloudbreakTestDto;
import com.sequenceiq.it.cloudbreak.microservice.MicroserviceClient;
import com.sequenceiq.it.cloudbreak.util.wait.service.ResourceAwait;

@ExtendWith(MockitoExtension.class)
class TestContextTest {

    private static final Map<String, TestStatus> DESIRED_STATUSES = Map.of("status", TestStatus.DESIRED);

    @Mock
    private ResourceAwait resourceAwait;

    @Mock
    private CloudbreakTestDto entity;

    @Mock
    private CloudbreakUser actingUser;

    @Mock
    private MicroserviceClient client;

    @Mock
    private Await<CloudbreakTestDto, MicroserviceClient> customAwait;

    private TestContext underTest;

    @BeforeEach
    void setUp() {
        underTest = spy(new TestContext() { });
        ReflectionTestUtils.setField(underTest, "resourceAwait", resourceAwait);
        doReturn(actingUser).when(underTest).setActingUser(any(RunningParameter.class));
        doReturn(client).when(underTest).getMicroserviceClient(any(), any());
    }

    @Test
    void testAwaitSkipsCustomAndResourceAwaitWhenPreviousErrorExistsAndSkipOnFail() {
        underTest.getExceptionMap().put("key", new RuntimeException("boom"));

        underTest.await(entity, DESIRED_STATUSES, RunningParameter.doNotWaitForFlow(), customAwait);

        verifyNoInteractions(customAwait);
        verifyNoInteractions(resourceAwait);
    }

    @Test
    void testAwaitInvokesCustomAndResourceAwaitWhenNoPreviousError() {
        underTest.await(entity, DESIRED_STATUSES, RunningParameter.doNotWaitForFlow(), customAwait);

        verify(customAwait).await(any(), any(), any(), any());
        verify(resourceAwait).await(any(), any(), any(), any(), any(), anyInt(), anyInt(), any());
    }

    @Test
    void testAwaitInvokesCustomAwaitWhenPreviousErrorExistsButSkipOnFailIsFalse() {
        underTest.getExceptionMap().put("key", new RuntimeException("boom"));

        underTest.await(entity, DESIRED_STATUSES, RunningParameter.doNotWaitForFlow().withSkipOnFail(false), customAwait);

        verify(customAwait).await(any(), any(), any(), any());
    }

    private enum TestStatus {
        DESIRED
    }
}
