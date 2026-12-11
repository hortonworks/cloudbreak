package com.sequenceiq.it.cloudbreak.await.sdx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.dyngr.exception.PollerStoppedException;
import com.sequenceiq.common.api.type.ConfigStalenessState;
import com.sequenceiq.it.cloudbreak.context.RunningParameter;
import com.sequenceiq.it.cloudbreak.context.TestContext;
import com.sequenceiq.it.cloudbreak.dto.sdx.SdxInternalTestDto;
import com.sequenceiq.it.cloudbreak.microservice.SdxClient;
import com.sequenceiq.sdx.api.model.SdxClusterDetailResponse;
import com.sequenceiq.sdx.api.model.SdxConfigStalenessResponse;

@ExtendWith(MockitoExtension.class)
class SdxConfigStalenessAwaitTest {

    @Mock
    private TestContext testContext;

    @Mock
    private SdxInternalTestDto testDto;

    @Mock
    private SdxClient client;

    private final Map<String, Exception> exceptionMap = new HashMap<>();

    private SdxConfigStalenessAwait underTest;

    @BeforeEach
    void setUp() {
        when(testContext.getPollingDurationOrTheDefault(any())).thenReturn(Duration.ofMillis(1));
        underTest = new SdxConfigStalenessAwait(ConfigStalenessState.STALE);
    }

    @Test
    void testAwaitFinishesWhenDesiredStateReached() {
        when(testDto.getResponse()).thenReturn(response(ConfigStalenessState.STALE));
        RunningParameter runningParameter = RunningParameter.emptyRunningParameter();

        underTest.await(testContext, testDto, client, runningParameter);

        assertTrue(exceptionMap.isEmpty());
        verify(testDto, times(1)).refresh();
        verify(testContext).getPollingDurationOrTheDefault(runningParameter);
    }

    @Test
    void testAwaitFinishesOnLaterAttempt() {
        when(testDto.getResponse()).thenReturn(response(ConfigStalenessState.UP_TO_DATE), response(ConfigStalenessState.STALE));

        underTest.await(testContext, testDto, client, RunningParameter.emptyRunningParameter());

        assertTrue(exceptionMap.isEmpty());
        verify(testDto, times(2)).refresh();
    }

    @Test
    void testAwaitRecordsPollerStoppedExceptionWhenDesiredStateNeverReached() {
        when(testContext.getExceptionMap()).thenReturn(exceptionMap);
        when(testDto.getResponse()).thenReturn(response(ConfigStalenessState.UP_TO_DATE));
        underTest = new SdxConfigStalenessAwait(ConfigStalenessState.STALE, Duration.ofMillis(50));

        underTest.await(testContext, testDto, client, RunningParameter.emptyRunningParameter());

        assertEquals(1, exceptionMap.size());
        assertInstanceOf(PollerStoppedException.class, exceptionMap.values().iterator().next());
        verify(testDto, atLeastOnce()).refresh();
    }

    private SdxClusterDetailResponse response(ConfigStalenessState state) {
        SdxConfigStalenessResponse staleness = new SdxConfigStalenessResponse();
        staleness.setState(state.name());
        SdxClusterDetailResponse response = new SdxClusterDetailResponse();
        response.setConfigStaleness(staleness);
        return response;
    }
}
