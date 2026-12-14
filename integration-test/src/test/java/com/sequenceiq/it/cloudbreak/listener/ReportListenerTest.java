package com.sequenceiq.it.cloudbreak.listener;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.testng.ITestContext;
import org.testng.ITestNGMethod;
import org.testng.ITestResult;
import org.testng.Reporter;

import com.sequenceiq.cloudbreak.common.mappable.CloudPlatform;
import com.sequenceiq.common.api.telemetry.response.LoggingResponse;
import com.sequenceiq.common.api.telemetry.response.TelemetryResponse;
import com.sequenceiq.freeipa.api.v1.freeipa.stack.model.describe.DescribeFreeIpaResponse;
import com.sequenceiq.it.cloudbreak.cloud.v4.CloudProviderProxy;
import com.sequenceiq.it.cloudbreak.context.TestContext;
import com.sequenceiq.it.cloudbreak.dto.freeipa.FreeIpaTestDto;
import com.sequenceiq.it.cloudbreak.search.KibanaProps;
import com.sequenceiq.it.cloudbreak.search.KibanaSearchUrl;
import com.sequenceiq.it.cloudbreak.util.CloudFunctionality;

@ExtendWith(MockitoExtension.class)
class ReportListenerTest {

    private static final String TEST_NAME = "testEnvironmentStopStart";

    private static final String FREEIPA_NAME = "env-freeipa";

    private static final String FREEIPA_CRN = "crn:cdp:freeipa:us-west-1:tenant:freeipa:freeipa-id";

    private static final String STORAGE_LOCATION = "s3a://bucket/logs";

    private static final String FREEIPA_LOGS_URL = "https://logs/cluster-logs/freeipa/env-freeipa_freeipa-id";

    @Mock
    private TestContext testContext;

    @Mock
    private ITestResult testResult;

    @Mock
    private ITestContext testNgContext;

    @Mock
    private ITestNGMethod testMethod;

    @Mock
    private CloudProviderProxy cloudProvider;

    @Mock
    private CloudFunctionality cloudFunctionality;

    private final ReportListener underTest = new ReportListener();

    private FreeIpaTestDto freeIpaTestDto;

    @BeforeEach
    void setUp() {
        KibanaProps kibanaProps = new KibanaProps();
        kibanaProps.setUrl("https://kibana");
        ReflectionTestUtils.setField(KibanaSearchUrl.class, "kibanaProps", kibanaProps);

        freeIpaTestDto = new FreeIpaTestDto(testContext);
        freeIpaTestDto.setName("generated-test-dto-name");
        freeIpaTestDto.setCloudPlatform(CloudPlatform.AWS);

        when(testResult.getParameters()).thenReturn(new Object[]{testContext});
        when(testResult.getName()).thenReturn(TEST_NAME);
        when(testResult.getTestContext()).thenReturn(testNgContext);
        when(testResult.getMethod()).thenReturn(testMethod);
        when(testContext.getResourceNames()).thenReturn(Map.of("FreeIpaTestDto", freeIpaTestDto));
        when(testContext.get(FreeIpaTestDto.class)).thenReturn(freeIpaTestDto);
    }

    @AfterEach
    void tearDown() {
        ReflectionTestUtils.setField(KibanaSearchUrl.class, "kibanaProps", null);
        Reporter.setCurrentTestResult(null);
    }

    @Test
    void testFreeIpaLogsUrlUsesStackNameAndCrnFromResponse() {
        freeIpaTestDto.setResponse(freeIpaResponse());
        when(testContext.getTestContext()).thenReturn(testContext);
        when(testContext.getCloudProvider()).thenReturn(cloudProvider);
        when(cloudProvider.getCloudPlatform()).thenReturn(CloudPlatform.AWS);
        when(cloudProvider.getCloudFunctionality()).thenReturn(cloudFunctionality);
        when(cloudFunctionality.getFreeIpaLogsUrl(FREEIPA_NAME, FREEIPA_CRN, STORAGE_LOCATION)).thenReturn(FREEIPA_LOGS_URL);

        underTest.onTestSuccess(testResult);

        verify(testNgContext).setAttribute(TEST_NAME + ReportListener.FI_STORAGE_URL, FREEIPA_LOGS_URL);
    }

    @Test
    void testNoFreeIpaLogsUrlWithoutResponse() {
        underTest.onTestSuccess(testResult);

        verify(testNgContext, never()).setAttribute(eq(TEST_NAME + ReportListener.FI_STORAGE_URL), any());
    }

    private DescribeFreeIpaResponse freeIpaResponse() {
        LoggingResponse logging = new LoggingResponse();
        logging.setStorageLocation(STORAGE_LOCATION);
        TelemetryResponse telemetry = new TelemetryResponse();
        telemetry.setLogging(logging);
        DescribeFreeIpaResponse response = new DescribeFreeIpaResponse();
        response.setName(FREEIPA_NAME);
        response.setCrn(FREEIPA_CRN);
        response.setTelemetry(telemetry);
        return response;
    }
}
