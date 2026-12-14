package com.sequenceiq.it.cloudbreak.listener;

import static com.sequenceiq.it.cloudbreak.log.Log.log;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

import jakarta.inject.Inject;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.testng.ITestResult;
import org.testng.Reporter;
import org.testng.TestListenerAdapter;

import com.google.common.collect.Iterables;
import com.sequenceiq.it.cloudbreak.cloud.v4.CommonCloudProperties;
import com.sequenceiq.it.cloudbreak.context.MeasuredTestContext;
import com.sequenceiq.it.cloudbreak.context.TestContext;
import com.sequenceiq.it.cloudbreak.dto.AbstractTestDto;
import com.sequenceiq.it.cloudbreak.dto.distrox.DistroXTestDto;
import com.sequenceiq.it.cloudbreak.dto.freeipa.FreeIpaTestDto;
import com.sequenceiq.it.cloudbreak.dto.sdx.SdxInternalTestDto;
import com.sequenceiq.it.cloudbreak.dto.sdx.SdxTestDto;
import com.sequenceiq.it.cloudbreak.search.SearchUrl;
import com.sequenceiq.it.cloudbreak.search.SearchUrlFactory;
import com.sequenceiq.it.cloudbreak.search.Searchable;

public class ReportListener extends TestListenerAdapter {

    public static final String SEARCH_URL = "searchUrl";

    public static final String FI_STORAGE_URL = "freeipaStorageUrl";

    public static final String DL_STORAGE_URL = "datalakeStorageUrl";

    public static final String DH_STORAGE_URL = "datahubStorageUrl";

    public static final String MEASUREMENTS = "measurements";

    private static final Logger LOGGER = LoggerFactory.getLogger(ReportListener.class);

    @Inject
    private CommonCloudProperties commonCloudProperties;

    @Override
    public void onTestFailure(ITestResult tr) {
        logUrl(tr);
        logMeasurements(tr);
        log(tr);
        Reporter.setCurrentTestResult(tr);
        super.onTestFailure(tr);
    }

    @Override
    public void onTestSuccess(ITestResult tr) {
        logUrl(tr);
        logMeasurements(tr);
        Reporter.setCurrentTestResult(tr);
        super.onTestSuccess(tr);
    }

    @Override
    public void onTestSkipped(ITestResult tr) {
        logUrl(tr);
        logMeasurements(tr);
        Reporter.setCurrentTestResult(tr);
        super.onTestSkipped(tr);
    }

    private void logUrl(ITestResult tr) {
        TestContext testContext;
        Object[] parameters = tr.getParameters();
        if (parameters == null || parameters.length == 0) {
            return;
        }
        try {
            testContext = (TestContext) parameters[0];
        } catch (ClassCastException e) {
            return;
        }
        Iterable<Searchable> searchables = Iterables.filter(testContext.getResourceNames().values(), Searchable.class);
        List<Searchable> listOfSearchables = StreamSupport.stream(searchables.spliterator(), false).collect(Collectors.toList());
        if (listOfSearchables.isEmpty()) {
            return;
        }
        SearchUrl searchUrl = SearchUrlFactory.getSearchUrl();
        Date startTime = tr.getTestContext().getStartDate();
        Date endTime = tr.getTestContext().getEndDate();
        SimpleDateFormat formatter = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.S'Z'");
        if (startTime == null) {
            startTime = new Date(tr.getStartMillis());
            LOGGER.warn("ITestResult Test Context ::: Start date is null! So we are using ITestResult Start time: {}!", formatter.format(startTime));
        }
        if (endTime == null) {
            endTime = new Date(tr.getEndMillis());
            LOGGER.warn("ITestResult Test Context ::: End date is null! So we are using ITestResult End time: {}!", formatter.format(endTime));
        }
        tr.getTestContext().setAttribute(tr.getName() + SEARCH_URL, searchUrl.getSearchUrl(listOfSearchables, startTime, endTime));

        generateClusterLogsUrl(tr, testContext.get(FreeIpaTestDto.class), FI_STORAGE_URL, freeIpa -> freeIpa.getResponse().getName());
        generateClusterLogsUrl(tr, testContext.get(SdxTestDto.class), DL_STORAGE_URL, dataLake -> dataLake.getResponse().getName());
        generateClusterLogsUrl(tr, testContext.get(SdxInternalTestDto.class), DL_STORAGE_URL, dataLake -> dataLake.getResponse().getName());
        generateClusterLogsUrl(tr, testContext.get(DistroXTestDto.class), DH_STORAGE_URL, dataHub -> dataHub.getResponse().getName());
    }

    private void logMeasurements(ITestResult tr) {
        Object[] parameters = tr.getParameters();
        MeasuredTestContext measuredTestContext;
        if (parameters == null || parameters.length == 0) {
            return;
        } else if (parameters[0] instanceof MeasuredTestContext) {
            measuredTestContext = (MeasuredTestContext) parameters[0];
        } else {
            return;
        }
        tr.setAttribute(tr.getName() + MEASUREMENTS, measuredTestContext.getMeasure());
    }

    private <T extends AbstractTestDto<?, ?, ?, ?>> void generateClusterLogsUrl(ITestResult tr, T testDto, String storageUrlAttribute,
            Function<T, String> resourceNameFromResponse) {
        if (testDto == null) {
            return;
        }
        String testDtoName = testDto.getClass().getSimpleName();
        if (testDto.getResponse() == null) {
            LOGGER.info("Cannot generate cluster logs URL for '{}' testDTO, because it has no response!", testDtoName);
            return;
        }
        try {
            String resourceName = resourceNameFromResponse.apply(testDto);
            String resourceCrn = testDto.getCrn();
            LOGGER.info("Getting cluster logs for '{}' resource with '{}' name and '{}' Crn...", testDtoName, resourceName, resourceCrn);
            String clusterLogsUrl = testDto.getCloudStorageUrl(resourceName, resourceCrn);
            tr.getTestContext().setAttribute(tr.getName() + storageUrlAttribute, clusterLogsUrl);
            LOGGER.info("Cluster logs cloud storage: {}:{}", tr.getName() + storageUrlAttribute, clusterLogsUrl);
        } catch (Exception e) {
            LOGGER.warn("Cannot generate cluster logs for '{}' resource, because of the following ERROR: ", testDtoName, e);
        }
    }
}
