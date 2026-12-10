package com.sequenceiq.it.cloudbreak.action.v4.environment;

import org.apache.commons.lang3.StringUtils;

import com.sequenceiq.environment.api.v1.environment.model.response.CreateEnvironmentResponse;
import com.sequenceiq.environment.api.v1.environment.model.response.DetailedEnvironmentResponse;
import com.sequenceiq.it.cloudbreak.context.TestContext;
import com.sequenceiq.it.cloudbreak.dto.environment.EnvironmentTestDto;
import com.sequenceiq.it.cloudbreak.log.Log;
import com.sequenceiq.it.cloudbreak.microservice.EnvironmentClient;
import com.sequenceiq.it.cloudbreak.util.EnvironmentCreationJitter;
import com.sequenceiq.it.cloudbreak.util.FlowIdentifierUtil;

public class EnvironmentCreateAction extends AbstractEnvironmentAction {

    private final EnvironmentCreationJitter environmentCreationJitter;

    public EnvironmentCreateAction(EnvironmentCreationJitter environmentCreationJitter) {
        this.environmentCreationJitter = environmentCreationJitter;
    }

    @Override
    protected EnvironmentTestDto environmentAction(TestContext testContext, EnvironmentTestDto testDto, EnvironmentClient client) throws Exception {
        if (!StringUtils.equals(testContext.getExistingResourceNames().get(EnvironmentTestDto.class), testDto.getName())) {
            environmentCreationJitter.delayIfNeeded(testDto.getName());
            Log.whenJson("Environment post request: ", testDto.getRequest());
            CreateEnvironmentResponse createEnvironmentResponse = client.getDefaultClient(testContext).environmentV1Endpoint().post(testDto.getRequest());
            testDto.setResponse(createEnvironmentResponse);
            // TODO CB-31776 Temporarily disable flow check as mandatory - Until CB-31545 reaches prod
            if (createEnvironmentResponse.getFlowIdentifier() != null) {
                testDto.setFlow("environmentCreateFlow", createEnvironmentResponse.getFlowIdentifier());
            }
        } else {
            DetailedEnvironmentResponse detailedEnvironmentResponse = client.getDefaultClient(testContext).environmentV1Endpoint().getByName(testDto.getName());
            if (detailedEnvironmentResponse != null) {
                testDto.setResponse(detailedEnvironmentResponse);
                testDto.setFlow("environmentCreateFlow", FlowIdentifierUtil.getLastFlowIdentifier(
                        client.getDefaultClient(testContext).flowEndpoint(), detailedEnvironmentResponse.getCrn()));
            }
        }
        Log.whenJson("Environment response: ", testDto.getResponse());
        return testDto;
    }
}