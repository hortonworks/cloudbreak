package com.sequenceiq.notification.generator.mail;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.List;

import jakarta.inject.Inject;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import com.sequenceiq.cloudbreak.util.FreeMarkerTemplateUtils;
import com.sequenceiq.notification.generator.dto.NotificationGeneratorDto;
import com.sequenceiq.notification.scheduled.register.dto.BaseNotificationRegisterAdditionalDataDtos;
import com.sequenceiq.notification.scheduled.register.dto.clusterhealth.ActionResult;
import com.sequenceiq.notification.scheduled.register.dto.clusterhealth.ClusterHealthNotificationAdditionalDataDto;
import com.sequenceiq.notification.scheduled.register.dto.clusterhealth.InstanceStatusDto;

import freemarker.template.Configuration;
import freemarker.template.TemplateException;

@ExtendWith(SpringExtension.class)
@SpringBootTest(classes = {
        FreeMarkerTemplateUtils.class,
        TestFreemarkerConfiguration.class
})
class StackHealthEmailTemplateIntegrationTest {

    private static final String TEMPLATE = "templates/stack/email/stack_health_template.ftl";

    private static final String RESOURCE_NAME = "my-dh-cluster";

    private static final String RESOURCE_CRN = "crn:cdp:datahub:us-west-1:test-account:cluster:test-crn";

    private static final String CONSOLE_URL = "https://console.example.com/datahub/clusters/my-dh-cluster";

    private static final String DATE_TIME = "Nov 16, 2026 02:00 (UTC)";

    @Inject
    private Configuration freemarkerConfiguration;

    @Inject
    private FreeMarkerTemplateUtils freeMarkerTemplateUtils;

    @Test
    void failedRendersAdvisoryAndImpactedResources() throws Exception {
        ClusterHealthNotificationAdditionalDataDto data = baseBuilder()
                .statusReason("Instances are unreachable")
                .addInstance(instance("worker1", "compute", "FAILED"))
                .addInstance(instance("master0", "master", "STOPPED"))
                .build();

        Document document = Jsoup.parse(render(data), "UTF-8");

        assertSharedLayout(document);
        assertThat(document.title()).isEqualTo("Action Required: Cloudera Alert");
        assertThat(document.text())
                .contains("Action Required")
                .contains("Data Hub Status Change")
                .contains(DATE_TIME)
                .contains("The Repair operation on the following Data Hub failed:")
                .doesNotContain("remains fully operational");

        Element advisory = document.selectFirst("td.alert-content");
        assertThat(advisory).isNotNull();
        assertThat(advisory.text())
                .contains("Advisory Details:")
                .contains("Data Hub: " + RESOURCE_NAME)
                .contains("Operation: Repair")
                .contains("Failure Reason: Instances are unreachable")
                .contains("Date/Time: " + DATE_TIME)
                .contains("Status: Failure")
                .doesNotContain("Warning (Non-Critical)");
        assertThat(advisory.selectFirst("a").attr("href")).isEqualTo(CONSOLE_URL);

        assertThat(document.selectFirst("h3.table-title").text()).isEqualTo("Impacted Resources");
        assertThat(document.select("table.data-table th.th-style").eachText()).containsExactly("Instance ID", "Group Name", "Status");
        Elements rows = document.select("table.data-table tbody tr");
        assertThat(rows).hasSize(2);
        assertRow(rows.get(0), "master0", "master", "Stopped");
        assertRow(rows.get(1), "worker1", "compute", "Failed");

        assertCta(document);
    }

    @Test
    void alertedRendersWarningAdvisory() throws Exception {
        ClusterHealthNotificationAdditionalDataDto data = baseBuilder()
                .actionResult(ActionResult.ALERTED)
                .mainTitle("Attention Needed")
                .operationMessage("is running low on disk space")
                .statusReason("Disk usage above 90%")
                .build();

        Document document = Jsoup.parse(render(data), "UTF-8");

        assertSharedLayout(document);
        assertThat(document.title()).isEqualTo("Attention Needed: Cloudera Alert");
        assertThat(document.text())
                .contains("Your Data Hub " + RESOURCE_NAME + " is running low on disk space.")
                .contains("Your environment remains fully operational")
                .doesNotContain("on the following Data Hub");
        Element advisory = document.selectFirst("td.alert-content");
        assertThat(advisory).isNotNull();
        assertThat(advisory.text())
                .contains("Reason: Disk usage above 90%")
                .contains("Status: Warning (Non-Critical)")
                .doesNotContain("Failure Reason:")
                .doesNotContain("Status: Failure");
        assertThat(document.select("table.data-table")).isEmpty();
        assertCta(document);
    }

    @Test
    void noStatusReasonAndNoInstancesOmitsAdvisoryAndTable() throws Exception {
        Document document = Jsoup.parse(render(baseBuilder().build()), "UTF-8");

        assertSharedLayout(document);
        assertThat(document.select("td.alert-content")).isEmpty();
        assertThat(document.select("table.data-table")).isEmpty();
        assertCta(document);
    }

    private ClusterHealthNotificationAdditionalDataDto.ClusterHealthNotificationAdditionalDataDtoBuilder baseBuilder() {
        return ClusterHealthNotificationAdditionalDataDto.builder()
                .name(RESOURCE_NAME)
                .crn(RESOURCE_CRN)
                .operation("Repair")
                .stackType("Data Hub")
                .dateTimeString(DATE_TIME)
                .controlPlaneUrl(CONSOLE_URL);
    }

    private InstanceStatusDto instance(String name, String groupName, String status) {
        return InstanceStatusDto.builder()
                .name(name)
                .groupName(groupName)
                .status(status)
                .url(CONSOLE_URL + "/instances/" + name)
                .build();
    }

    private void assertSharedLayout(Document document) {
        assertThat(document.select("img[alt=CLOUDERA]")).hasSize(1);
        assertThat(document.select("td.content-padding p.greeting").text()).isEqualTo("Hello,");
        assertThat(document.selectFirst("td.footer-bg").text())
                .contains("Cloudera, Inc. All rights reserved.")
                .contains("Terms & Conditions")
                .contains("Privacy Policy and Data Policy");
    }

    private void assertRow(Element row, String name, String groupName, String status) {
        Elements cells = row.select("td");
        assertThat(cells.eachText()).containsExactly(name, groupName, status);
        assertThat(cells.get(0).selectFirst("a").attr("href")).isEqualTo(CONSOLE_URL + "/instances/" + name);
        assertThat(cells.get(2).attr("style")).contains("color: #");
    }

    private void assertCta(Document document) {
        Element cta = document.selectFirst("a.btn-primary");
        assertThat(cta).isNotNull();
        assertThat(cta.attr("href")).isEqualTo(CONSOLE_URL);
        assertThat(cta.text()).isEqualTo("Data Hub Status");
    }

    private String render(ClusterHealthNotificationAdditionalDataDto data) throws IOException, TemplateException {
        NotificationGeneratorDto dto = NotificationGeneratorDto.builder()
                .additionalData(BaseNotificationRegisterAdditionalDataDtos.<ClusterHealthNotificationAdditionalDataDto>builder()
                        .results(List.of(data))
                        .build())
                .accountId("test-account")
                .name(RESOURCE_NAME)
                .resourceCrn(RESOURCE_CRN)
                .resourceName(RESOURCE_NAME)
                .build();
        return freeMarkerTemplateUtils.processTemplateIntoString(
                freeMarkerTemplateUtils.template(freemarkerConfiguration, TEMPLATE, "STACK_HEALTH"), dto);
    }
}
