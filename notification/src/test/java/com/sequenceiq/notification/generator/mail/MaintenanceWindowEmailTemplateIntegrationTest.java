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
import com.sequenceiq.notification.scheduled.register.dto.maintenance.MaintenanceNotificationKind;
import com.sequenceiq.notification.scheduled.register.dto.maintenance.MaintenanceTaskDisplayStatus;
import com.sequenceiq.notification.scheduled.register.dto.maintenance.MaintenanceTaskStatusDto;
import com.sequenceiq.notification.scheduled.register.dto.maintenance.MaintenanceWindowNotificationAdditionalDataDto;

import freemarker.template.Configuration;
import freemarker.template.TemplateException;

@ExtendWith(SpringExtension.class)
@SpringBootTest(classes = {
        FreeMarkerTemplateUtils.class,
        TestFreemarkerConfiguration.class
})
class MaintenanceWindowEmailTemplateIntegrationTest {

    private static final String TEMPLATE = "templates/maintenance/email/maintenance_window_template.ftl";

    private static final String RESOURCE_CRN = "crn:cdp:datahub:us-west-1:test-account:cluster:test-crn";

    private static final String CONSOLE_URL = "https://console.example.com/datahub/clusters/my-dh-cluster";

    @Inject
    private Configuration freemarkerConfiguration;

    @Inject
    private FreeMarkerTemplateUtils freeMarkerTemplateUtils;

    @Test
    void digestRendersSharedLayoutAdvisoryAndTaskTable() throws Exception {
        String html = render(digestData());
        Document document = Jsoup.parse(html, "UTF-8");

        assertSharedLayout(document);
        assertThat(document.title()).isEqualTo("Maintenance Completed: Cloudera Maintenance");
        assertThat(document.text())
                .contains("Maintenance Completed")
                .contains("Scheduled maintenance completed")
                .contains("Data Hub · my-dh-cluster")
                .contains("Scheduled maintenance has finished for your Data Hub my-dh-cluster")
                .doesNotContain("Scheduled maintenance will run");

        Element advisory = document.selectFirst("td.alert-content");
        assertThat(advisory).isNotNull();
        assertThat(advisory.text())
                .contains("Maintenance Details:")
                .contains("Environment: my-env")
                .contains("Window: Nov 16, 2026 02:00–03:00 (UTC)")
                .contains("Recurrence: Every Sunday 02:00 UTC")
                .contains("Status: Completed with 1 failure");
        Element outcome = advisory.selectFirst("span");
        assertThat(outcome).isNotNull();
        assertThat(outcome.attr("style")).contains("color: #B00020");

        assertThat(document.selectFirst("h3.table-title").text()).isEqualTo("Maintenance Tasks");
        assertThat(document.select("table.data-table th.th-style").eachText()).containsExactly("Task", "Status", "Detail");
        Elements rows = document.select("table.data-table tbody tr");
        assertThat(rows).hasSize(4);
        assertRow(rows.get(0), "Secret rotation", "COMPLETED", "#120046", "—");
        assertRow(rows.get(1), "Gateway certificate rotation", "FAILED", "#B00020", "Orchestrator timed out; see run details in console");
        assertRow(rows.get(2), "Compute monitoring credentials", "SKIPPED", "#5F6D7E", "Window elapsed before task started");
        assertRow(rows.get(3), "CM intermediate CA certificate", "NOT RUN", "#5F6D7E", "Window ended before task started");

        assertThat(document.text()).contains("Next window: Nov 23, 2026 02:00 (UTC)");
        Element cta = document.selectFirst("a.btn-primary");
        assertThat(cta).isNotNull();
        assertThat(cta.attr("href")).isEqualTo(CONSOLE_URL);
        assertThat(cta.text()).isEqualTo("Data Hub Maintenance");
    }

    @Test
    void upcomingRendersScheduledTasksAndUpcomingIntro() throws Exception {
        String html = render(upcomingData());
        Document document = Jsoup.parse(html, "UTF-8");

        assertSharedLayout(document);
        assertThat(document.text())
                .contains("Upcoming Maintenance")
                .contains("Scheduled maintenance in 24 hours")
                .contains("Scheduled maintenance will run on your Data Lake my-dl")
                .doesNotContain("Scheduled maintenance has finished");
        assertThat(document.selectFirst("td.alert-content").text()).doesNotContain("Status:");
        Elements rows = document.select("table.data-table tbody tr");
        assertThat(rows).hasSize(2);
        assertRow(rows.get(0), "Secret rotation", "SCHEDULED", "#5555F9", "—");
        assertRow(rows.get(1), "Gateway certificate rotation", "SCHEDULED", "#5555F9", "—");
    }

    @Test
    void optionalFieldsAbsentAreOmitted() throws Exception {
        MaintenanceWindowNotificationAdditionalDataDto data = MaintenanceWindowNotificationAdditionalDataDto.builder()
                .name("my-env")
                .crn(RESOURCE_CRN)
                .kind(MaintenanceNotificationKind.DIGEST)
                .mainTitle("Maintenance Completed")
                .headline("Scheduled maintenance completed")
                .resourceType("FreeIPA")
                .windowString("Nov 16, 2026 02:00–03:00 (UTC)")
                .outcome("Completed successfully", MaintenanceTaskDisplayStatus.COMPLETED)
                .build();

        Document document = Jsoup.parse(render(data, "my-env"), "UTF-8");

        assertSharedLayout(document);
        assertThat(document.text())
                .contains("FreeIPA · my-env")
                .doesNotContain("Environment:")
                .doesNotContain("Recurrence:")
                .doesNotContain("Next window:");
        assertThat(document.select("table.data-table")).isEmpty();
        assertThat(document.select("a.btn-primary")).isEmpty();
    }

    @Test
    void htmlInDynamicValuesIsEscaped() throws Exception {
        MaintenanceWindowNotificationAdditionalDataDto data = MaintenanceWindowNotificationAdditionalDataDto.builder()
                .name("my-dh-cluster")
                .crn(RESOURCE_CRN)
                .kind(MaintenanceNotificationKind.DIGEST)
                .mainTitle("Maintenance Completed")
                .headline("Scheduled maintenance completed")
                .resourceType("Data Hub")
                .windowString("Nov 16, 2026 02:00–03:00 (UTC)")
                .outcome("Completed with 1 failure", MaintenanceTaskDisplayStatus.FAILED)
                .addTask(MaintenanceTaskStatusDto.builder()
                        .taskName("Secret rotation")
                        .status(MaintenanceTaskDisplayStatus.FAILED)
                        .detail("<script>alert('x')</script>")
                        .build())
                .build();

        String html = render(data);

        assertThat(html).doesNotContain("<script>").contains("&lt;script&gt;");
    }

    @Test
    void controlPlaneUrlIsEscapedInCtaHref() throws Exception {
        MaintenanceWindowNotificationAdditionalDataDto data = MaintenanceWindowNotificationAdditionalDataDto.builder()
                .name("my-dh-cluster")
                .crn(RESOURCE_CRN)
                .kind(MaintenanceNotificationKind.UPCOMING)
                .mainTitle("Upcoming Maintenance")
                .headline("Scheduled maintenance in 24 hours")
                .resourceType("Data Hub")
                .windowString("Nov 23, 2026 02:00–03:00 (UTC)")
                .controlPlaneUrl("https://console.example.com/x\" onclick=\"alert(1)")
                .build();

        String html = render(data);

        assertThat(html).doesNotContain("\" onclick=").contains("x&quot; onclick=&quot;alert(1)");
        Element cta = Jsoup.parse(html, "UTF-8").selectFirst("a.btn-primary");
        assertThat(cta).isNotNull();
        assertThat(cta.attributes().hasKey("onclick")).isFalse();
    }

    private void assertSharedLayout(Document document) {
        assertThat(document.select("img[alt=CLOUDERA]")).hasSize(1);
        assertThat(document.select("td.content-padding p.greeting").text()).isEqualTo("Hello,");
        assertThat(document.selectFirst("td.footer-bg").text())
                .contains("Cloudera, Inc. All rights reserved.")
                .contains("Terms & Conditions")
                .contains("Privacy Policy and Data Policy");
    }

    private void assertRow(Element row, String task, String status, String color, String detail) {
        Elements cells = row.select("td");
        assertThat(cells.eachText()).containsExactly(task, status, detail);
        assertThat(cells.get(1).attr("style")).contains("color: " + color);
    }

    private String render(MaintenanceWindowNotificationAdditionalDataDto data) throws IOException, TemplateException {
        return render(data, data.getName());
    }

    private String render(MaintenanceWindowNotificationAdditionalDataDto data, String resourceName) throws IOException, TemplateException {
        NotificationGeneratorDto dto = NotificationGeneratorDto.builder()
                .additionalData(BaseNotificationRegisterAdditionalDataDtos.<MaintenanceWindowNotificationAdditionalDataDto>builder()
                        .results(List.of(data))
                        .build())
                .accountId("test-account")
                .name(resourceName)
                .resourceCrn(RESOURCE_CRN)
                .resourceName(resourceName)
                .build();
        return freeMarkerTemplateUtils.processTemplateIntoString(
                freeMarkerTemplateUtils.template(freemarkerConfiguration, TEMPLATE, "MAINTENANCE_WINDOW"), dto);
    }

    private MaintenanceWindowNotificationAdditionalDataDto digestData() {
        return MaintenanceWindowNotificationAdditionalDataDto.builder()
                .name("my-dh-cluster")
                .crn(RESOURCE_CRN)
                .kind(MaintenanceNotificationKind.DIGEST)
                .mainTitle("Maintenance Completed")
                .headline("Scheduled maintenance completed")
                .resourceType("Data Hub")
                .environmentName("my-env")
                .windowString("Nov 16, 2026 02:00–03:00 (UTC)")
                .recurrence("Every Sunday 02:00 UTC")
                .outcome("Completed with 1 failure", MaintenanceTaskDisplayStatus.FAILED)
                .addTask(task("Secret rotation", MaintenanceTaskDisplayStatus.COMPLETED, null))
                .addTask(task("Gateway certificate rotation", MaintenanceTaskDisplayStatus.FAILED,
                        "Orchestrator timed out; see run details in console"))
                .addTask(task("Compute monitoring credentials", MaintenanceTaskDisplayStatus.SKIPPED, "Window elapsed before task started"))
                .addTask(task("CM intermediate CA certificate", MaintenanceTaskDisplayStatus.NOT_RUN, "Window ended before task started"))
                .nextWindowString("Nov 23, 2026 02:00 (UTC)")
                .controlPlaneUrl(CONSOLE_URL)
                .build();
    }

    private MaintenanceWindowNotificationAdditionalDataDto upcomingData() {
        return MaintenanceWindowNotificationAdditionalDataDto.builder()
                .name("my-dl")
                .crn("crn:cdp:datalake:us-west-1:test-account:datalake:test-crn")
                .kind(MaintenanceNotificationKind.UPCOMING)
                .mainTitle("Upcoming Maintenance")
                .headline("Scheduled maintenance in 24 hours")
                .resourceType("Data Lake")
                .environmentName("my-env")
                .windowString("Nov 23, 2026 02:00–03:00 (UTC)")
                .recurrence("Every Sunday 02:00 UTC")
                .addTask(task("Secret rotation", MaintenanceTaskDisplayStatus.SCHEDULED, null))
                .addTask(task("Gateway certificate rotation", MaintenanceTaskDisplayStatus.SCHEDULED, null))
                .controlPlaneUrl(CONSOLE_URL)
                .build();
    }

    private MaintenanceTaskStatusDto task(String name, MaintenanceTaskDisplayStatus status, String detail) {
        return MaintenanceTaskStatusDto.builder()
                .taskName(name)
                .status(status)
                .detail(detail)
                .build();
    }
}
