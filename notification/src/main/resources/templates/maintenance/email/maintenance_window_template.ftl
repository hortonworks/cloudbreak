<#--
  Maintenance-window email, built only from the shared Cloudera layout so it keeps the same look as every other
  Cloudbreak notification. Model: additionalData.results[0] is a MaintenanceWindowNotificationAdditionalDataDto.
  kind == "upcoming": heads-up before the window opens (tasks are SCHEDULED).
  kind == "digest":   one summary per window with the outcome of every task.
-->
<#import "/templates/common/email/cloudera_email_layout.ftl" as layout>
<#assign result = additionalData.results[0]>
<#assign resourceName = name?html>
<@layout.page
        title="${result.mainTitle?html}: Cloudera Maintenance"
        mainTitle=result.mainTitle?html
        headline=result.headline?html
        subline="${result.resourceType?html} &middot; ${resourceName}">
                            <p class="greeting">Hello,</p>

                            <#if result.kind == "upcoming">
                            <p class="body-text">
                                Scheduled maintenance will run on your ${result.resourceType?html} <strong>${resourceName}</strong> during the maintenance window below. No action is required: the tasks run automatically within the window.
                            </p>
                            <#else>
                            <p class="body-text">
                                Scheduled maintenance has finished for your ${result.resourceType?html} <strong>${resourceName}</strong>. Here is the outcome of each maintenance task:
                            </p>
                            </#if>

                            <@layout.advisoryBox label="Maintenance Details:">
                                            <#if result.environmentName?has_content>
                                            <strong>Environment:</strong> ${result.environmentName?html}<br>
                                            </#if>
                                            <strong>Window:</strong> ${result.windowString?html}<br>
                                            <#if result.recurrence?has_content>
                                            <strong>Recurrence:</strong> ${result.recurrence?html}<br>
                                            </#if>
                                            <#if result.outcomeSummary?has_content>
                                            <strong>Status:</strong> <span style="color: ${result.outcomeColor};font-weight: 700;">${result.outcomeSummary?html}</span><br>
                                            </#if>
                            </@layout.advisoryBox>

                            <#if result.tasks?has_content>
                                <@layout.dataTable title="Maintenance Tasks" headers=["Task", "Status", "Detail"]>
                                    <#list result.tasks as task>
                                        <tr>
                                            <td class="td-name" style="padding-right: 16px;">${task.taskName?html}</td>
                                            <td class="td-name" style="color: ${task.statusColor};font-weight: 700;padding-right: 16px;white-space: nowrap;">${task.status}</td>
                                            <td class="td-crn">${task.detail?html}</td>
                                        </tr>
                                    </#list>
                                </@layout.dataTable>
                            </#if>

                            <#if result.nextWindowString?has_content>
                            <p class="body-text">
                                <strong>Next window:</strong> ${result.nextWindowString?html}
                            </p>
                            </#if>

                            <#if result.controlPlaneUrl?has_content>
                            <table border="0" cellpadding="0" cellspacing="0" width="100%">
                                <tr>
                                    <td align="center">
                                        <@layout.ctaButton url=result.controlPlaneUrl?html text="${result.resourceType?html} Maintenance"/>
                                    </td>
                                </tr>
                            </table>
                            </#if>
</@layout.page>
