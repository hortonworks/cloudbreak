package com.sequenceiq.it.cloudbreak.await.sdx;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.dyngr.Polling;
import com.dyngr.core.AttemptResult;
import com.dyngr.core.AttemptResults;
import com.sequenceiq.common.api.type.ConfigStalenessState;
import com.sequenceiq.it.cloudbreak.await.Await;
import com.sequenceiq.it.cloudbreak.context.RunningParameter;
import com.sequenceiq.it.cloudbreak.context.TestContext;
import com.sequenceiq.it.cloudbreak.dto.sdx.SdxInternalTestDto;
import com.sequenceiq.it.cloudbreak.microservice.SdxClient;

public class SdxConfigStalenessAwait implements Await<SdxInternalTestDto, SdxClient> {

    private static final Logger LOGGER = LoggerFactory.getLogger(SdxConfigStalenessAwait.class);

    private static final Duration DEFAULT_MAX_DURATION = Duration.ofMinutes(30);

    private final ConfigStalenessState configStalenessState;

    private final Duration maxDuration;

    public SdxConfigStalenessAwait(ConfigStalenessState configStalenessState) {
        this(configStalenessState, DEFAULT_MAX_DURATION);
    }

    SdxConfigStalenessAwait(ConfigStalenessState configStalenessState, Duration maxDuration) {
        this.configStalenessState = configStalenessState;
        this.maxDuration = maxDuration;
    }

    @Override
    public SdxInternalTestDto await(TestContext testContext, SdxInternalTestDto testDto, SdxClient client, RunningParameter runningParameter) {
        try {
            Polling.stopAfterDelay(maxDuration.toMillis(), TimeUnit.MILLISECONDS)
                    .waitPeriodly(testContext.getPollingDurationOrTheDefault(runningParameter).toMillis(), TimeUnit.MILLISECONDS)
                    .run(() -> checkConfigStaleness(testDto));
        } catch (Exception e) {
            testContext.getExceptionMap().put(String.format("Cloudbreak await for Data Lake config staleness %s", testDto), e);
            LOGGER.error("Failure while waited for config staleness. Message: {}", e.getMessage(), e);
        }
        return testDto;
    }

    private AttemptResult<Void> checkConfigStaleness(SdxInternalTestDto testDto) {
        testDto.refresh();
        String configStalenessState = testDto.getResponse().getConfigStaleness().getState();
        LOGGER.debug("Current Data Lake config staleness state: {}", configStalenessState);
        return Objects.equals(configStalenessState, this.configStalenessState.name())
                ? AttemptResults.justFinish()
                : AttemptResults.justContinue();
    }
}
