package com.sequenceiq.it.cloudbreak.action.v4.environment;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.sequenceiq.environment.api.v1.environment.model.request.EnvironmentEditRequest;
import com.sequenceiq.it.cloudbreak.action.Action;
import com.sequenceiq.it.cloudbreak.context.TestContext;
import com.sequenceiq.it.cloudbreak.dto.environment.EnvironmentTestDto;
import com.sequenceiq.it.cloudbreak.log.Log;
import com.sequenceiq.it.cloudbreak.microservice.EnvironmentClient;
import com.sequenceiq.it.cloudbreak.util.FlowIdentifierUtil;

public class EnvironmentRefreshNetworkAction implements Action<EnvironmentTestDto, EnvironmentClient> {

    private static final Logger LOGGER = LoggerFactory.getLogger(EnvironmentRefreshNetworkAction.class);

    @Override
    public EnvironmentTestDto action(TestContext testContext, EnvironmentTestDto testDto, EnvironmentClient environmentClient) throws Exception {
        EnvironmentEditRequest request = new EnvironmentEditRequest();
        request.setRefreshNetwork(true);
        String crn = testDto.getResponse().getCrn();
        testDto.setResponse(environmentClient.getDefaultClient(testContext)
                .environmentV1Endpoint()
                .editByCrn(crn, request));
        testDto.setFlow("environmentRefreshNetworkFlow",
                FlowIdentifierUtil.getLastFlowIdentifier(environmentClient.getInternalClient(testContext).flowEndpoint(), crn));
        Log.when(LOGGER, "Environment refresh network edit action posted");
        return testDto;
    }
}
