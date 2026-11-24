<#import "/templates/common/email/cloudera_email_layout.ftl" as layout>
<#assign result = additionalData.results[0]>
<@layout.page
        title="${result.mainTitle}: Cloudera Alert"
        mainTitle=result.mainTitle
        headline="${result.stackType} Status Change"
        subline=result.dateTimeString>
                            <p class="greeting">Hello,</p>

                            <#if result.actionResult == "failed">
                            <p class="body-text" style="margin-bottom: 0px;">
                                The <strong>${result.operation}</strong> ${result.operationType} on the following ${result.stackType} ${result.actionResult}:
                            </p>
                            <table border="0" cellpadding="0" cellspacing="0" width="100%" role="presentation">
                                <tr>
                                    <td align="center" style="padding: 10px 0; font-family: 'Plus Jakarta Sans', Arial, Helvetica, sans-serif; font-size: 16px;">
                                        <a href="${result.controlPlaneUrl}" target="_blank"><strong>${name}</strong></a>
                                    </td>
                                </tr>
                            </table>
                            <#elseif result.actionResult == "alerted">
                            <p class="body-text" style="margin-bottom: 0px;">
                                Your ${result.stackType} <strong>${name}</strong> ${result.operationMessage}.
                            </p>
                            <p class="body-text" style="margin-bottom: 24px;">
                                Your environment remains fully operational, but action is recommended to maintain performance.
                            </p>
                            </#if>

                            <#if result.statusReason?has_content>
                                <@layout.advisoryBox label="Advisory Details:">
                                            <strong>${result.stackType}:</strong> <strong><a href="${result.controlPlaneUrl}" target="_blank">${name}</a></strong><br>
                                            <strong>Operation:</strong> ${result.operation}<br>
                                            <#if result.actionResult == "alerted">
                                            <strong>Reason:</strong> ${result.statusReason}<br>
                                            <#else>
                                            <strong>Failure Reason:</strong> ${result.statusReason}<br>
                                            </#if>
                                            <strong>Date/Time:</strong> ${result.dateTimeString}<br>
                                            <#if result.actionResult == "failed">
                                            <strong>Status:</strong> Failure<br>
                                            <#elseif result.actionResult == "alerted">
                                            <strong>Status:</strong> Warning (Non-Critical)<br>
                                            </#if>
                                </@layout.advisoryBox>
                            </#if>

                            <#if result.instances?has_content>
                                <@layout.dataTable title="Impacted Resources" headers=["Instance ID", "Group Name", "Status"]>
                                    <#list result.instances?sort_by("name") as item>
                                        <tr>
                                            <td class="td-name"><a href="${item.url}" target="_blank" style="display: block;">${item.name}</a></td>
                                            <td class="td-name">${item.groupName}</td>
                                            <td class="td-name" style="color: ${item.statusColor};font-weight: 700;">${item.status}</td>
                                        </tr>
                                    </#list>
                                </@layout.dataTable>
                            </#if>
                            <table border="0" cellpadding="0" cellspacing="0" width="100%">
                                <tr>
                                    <p class="body-text">
                                        To review the current status of the cluster and check available operations, please log in using the link below:
                                    </p>
                                </tr>
                                <tr>
                                    <td align="center">
                                        <@layout.ctaButton url=result.controlPlaneUrl text="${result.stackType} Status"/>
                                    </td>
                                </tr>
                                <tr>
                                    <p class="body-text">
                                        Please verify the cluster state and proceed with any required actions.
                                    </p>
                                </tr>
                            </table>
</@layout.page>
