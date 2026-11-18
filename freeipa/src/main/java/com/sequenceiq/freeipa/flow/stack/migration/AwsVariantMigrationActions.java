package com.sequenceiq.freeipa.flow.stack.migration;

import static com.sequenceiq.cloudbreak.event.ResourceEvent.AWS_VARIANT_MIGRATION_SECURITY_GROUP_CHECK_SKIPPED;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.FREEIPA_AWS_VARIANT_MIGRATION_FAILED;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.FREEIPA_AWS_VARIANT_MIGRATION_FINISHED;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.FREEIPA_AWS_VARIANT_MIGRATION_STARTED;
import static com.sequenceiq.freeipa.flow.stack.migration.AwsVariantMigrationEvent.AWS_VARIANT_MIGRATION_FAIL_HANDLED_EVENT;
import static com.sequenceiq.freeipa.flow.stack.migration.AwsVariantMigrationEvent.AWS_VARIANT_MIGRATION_FINALIZED_EVENT;
import static org.slf4j.LoggerFactory.getLogger;

import java.util.List;
import java.util.Map;

import jakarta.inject.Inject;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.statemachine.action.Action;

import com.sequenceiq.cloudbreak.cloud.event.resource.migration.aws.CreateResourcesRequest;
import com.sequenceiq.cloudbreak.cloud.event.resource.migration.aws.CreateResourcesResult;
import com.sequenceiq.cloudbreak.cloud.event.resource.migration.aws.DeleteCloudFormationRequest;
import com.sequenceiq.cloudbreak.cloud.event.resource.migration.aws.DeleteCloudFormationResult;
import com.sequenceiq.cloudbreak.common.event.Selectable;
import com.sequenceiq.cloudbreak.common.type.CloudConstants;
import com.sequenceiq.flow.core.PayloadConverter;
import com.sequenceiq.freeipa.api.v1.freeipa.stack.model.common.DetailedStackStatus;
import com.sequenceiq.freeipa.api.v1.freeipa.user.model.FailureDetails;
import com.sequenceiq.freeipa.api.v1.freeipa.user.model.SuccessDetails;
import com.sequenceiq.freeipa.entity.Operation;
import com.sequenceiq.freeipa.entity.Stack;
import com.sequenceiq.freeipa.flow.stack.CloudPlatformResponseToStackFailureConverter;
import com.sequenceiq.freeipa.flow.stack.StackEvent;
import com.sequenceiq.freeipa.flow.stack.StackFailureEvent;
import com.sequenceiq.freeipa.flow.stack.migration.event.AwsVariantMigrationTriggerEvent;
import com.sequenceiq.freeipa.metrics.FreeIpaMetricService;
import com.sequenceiq.freeipa.metrics.MetricType;
import com.sequenceiq.freeipa.service.EnvironmentService;
import com.sequenceiq.freeipa.service.operation.OperationService;
import com.sequenceiq.freeipa.service.stack.StackUpdater;

@Configuration
public class AwsVariantMigrationActions {

    private static final Logger LOGGER = getLogger(AwsVariantMigrationActions.class);

    @Inject
    private StackUpdater stackUpdater;

    @Inject
    private FreeIpaMetricService metricService;

    @Inject
    private EnvironmentService environmentService;

    @Bean(name = "CREATE_RESOURCES_STATE")
    public Action<?, ?> createResources() {
        return new AbstractAwsVariantMigrationAction<>(AwsVariantMigrationTriggerEvent.class) {

            @Override
            protected void doExecute(AwsVariantMigrationFlowContext context, AwsVariantMigrationTriggerEvent payload, Map<Object, Object> variables)
                    throws Exception {
                stackUpdater.updateStackStatus(context.getStack(), DetailedStackStatus.AWS_VARIANT_MIGRATION_IN_PROGRESS,
                        "Creating resources for AWS variant migration");
                getEventService().sendEventAndNotification(context.getStack(), context.getFlowTriggerUserCrn(), FREEIPA_AWS_VARIANT_MIGRATION_STARTED);
                CreateResourcesRequest request = new CreateResourcesRequest(context.getCloudContext(), context.getCloudCredential(), context.getCloudStack(),
                        payload.getHostGroupName());
                sendEvent(context, request.selector(), request);
            }

        };
    }

    @Bean(name = "DELETE_CLOUD_FORMATION_STATE")
    public Action<?, ?> deleteCloudFormation() {
        return new AbstractAwsVariantMigrationAction<>(CreateResourcesResult.class) {
            @Override
            protected void doExecute(AwsVariantMigrationFlowContext context, CreateResourcesResult payload, Map<Object, Object> variables) throws Exception {
                stackUpdater.updateStackStatus(context.getStack(), DetailedStackStatus.AWS_VARIANT_MIGRATION_IN_PROGRESS,
                        "Checking if CloudFormation stack is ready to be deleted");
                sendEvent(context);
            }

            @Override
            protected Selectable createRequest(AwsVariantMigrationFlowContext context) {
                return new DeleteCloudFormationRequest(context.getCloudContext(), context.getCloudCredential(), context.getCloudStack());
            }
        };
    }

    @Bean(name = "CHANGE_VARIANT_STATE")
    public Action<?, ?> changeVariant() {
        return new AbstractAwsVariantMigrationAction<>(DeleteCloudFormationResult.class) {
            @Override
            protected void doExecute(AwsVariantMigrationFlowContext context, DeleteCloudFormationResult payload, Map<Object, Object> variables)
                    throws Exception {
                stackUpdater.updateStackStatus(context.getStack(), DetailedStackStatus.AWS_VARIANT_MIGRATION_IN_PROGRESS,
                        "Checking if variant is ready to be changed");
                if (payload.isCloudFormationTemplateDeleted()) {
                    LOGGER.debug("Variant will be changed");
                    stackUpdater.updateVariant(payload.getResourceId(), CloudConstants.AWS_NATIVE);
                    environmentService.setFreeIpaPlatformVariant(context.getStack().getEnvironmentCrn(), CloudConstants.AWS_NATIVE);
                    LOGGER.info("Variant changed to AWS_NATIVE");
                    metricService.incrementMetricCounter(MetricType.AWS_VARIANT_MIGRATION_SUCCESSFUL, context.getStack());
                } else {
                    LOGGER.info("Variant won't be changed because the CF template exists");
                }
                if (StringUtils.isNotBlank(payload.getMissingSecurityGroupCheckPermission())) {
                    getEventService().sendEventAndNotification(context.getStack(), context.getFlowTriggerUserCrn(),
                            AWS_VARIANT_MIGRATION_SECURITY_GROUP_CHECK_SKIPPED, List.of(payload.getMissingSecurityGroupCheckPermission()));
                }
                getEventService().sendEventAndNotification(context.getStack(), context.getFlowTriggerUserCrn(), FREEIPA_AWS_VARIANT_MIGRATION_FINISHED);
                sendEvent(context);
            }

            @Override
            protected Selectable createRequest(AwsVariantMigrationFlowContext context) {
                return new StackEvent(AWS_VARIANT_MIGRATION_FINALIZED_EVENT.event(), context.getStack().getId());
            }
        };
    }

    @Bean(name = "AWS_VARIANT_MIGRATION_FAILED_STATE")
    public Action<?, ?> migrationFailed() {
        return new AbstractAwsVariantMigrationAction<>(StackFailureEvent.class) {

            @Inject
            private OperationService operationService;

            @Override
            protected void initPayloadConverterMap(List<PayloadConverter<StackFailureEvent>> payloadConverters) {
                payloadConverters.add(new CloudPlatformResponseToStackFailureConverter());
            }

            @Override
            protected void doExecute(AwsVariantMigrationFlowContext context, StackFailureEvent payload, Map<Object, Object> variables) throws Exception {
                String errorReason = getErrorReason(payload.getException());
                Stack stack = context.getStack();
                String environmentCrn = stack.getEnvironmentCrn();
                String message = String.format("Aws variant migration failed: %s", errorReason);
                SuccessDetails successDetails = new SuccessDetails(environmentCrn);
                FailureDetails failureDetails = new FailureDetails(environmentCrn, message);
                LOGGER.info(message, payload.getException());
                String statusReason = "AWS variant migration failed. " + errorReason;
                Operation operation = operationService.failOperation(stack.getAccountId(), getOperationId(variables), message,
                        List.of(successDetails), List.of(failureDetails));
                updateFailedStackStatusIfApplicable(stack, operation, statusReason);
                getEventService().sendEventAndNotification(stack, context.getFlowTriggerUserCrn(), FREEIPA_AWS_VARIANT_MIGRATION_FAILED, List.of(errorReason));
                sendFailedOperationNotificationIfApplicable(stack, context.getFlowTriggerUserCrn(), operation, statusReason);
                metricService.incrementMetricCounter(MetricType.AWS_VARIANT_MIGRATION_FAILED, stack, payload.getException());
                sendEvent(context, AWS_VARIANT_MIGRATION_FAIL_HANDLED_EVENT.event(), payload);
            }
        };
    }

}