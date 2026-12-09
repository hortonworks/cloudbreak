package com.sequenceiq.cloudbreak.service.blueprint;

import java.util.Optional;
import java.util.function.Predicate;

import jakarta.inject.Inject;

import org.apache.commons.lang3.Strings;
import org.springframework.stereotype.Component;

import com.sequenceiq.cloudbreak.api.endpoint.v4.common.ResourceStatus;
import com.sequenceiq.cloudbreak.auth.altus.EntitlementService;
import com.sequenceiq.cloudbreak.common.json.Json;
import com.sequenceiq.cloudbreak.domain.Blueprint;
import com.sequenceiq.cloudbreak.domain.BlueprintFile;
import com.sequenceiq.cloudbreak.domain.view.BlueprintView;
import com.sequenceiq.cloudbreak.service.runtimes.SupportedRuntimes;

@Component
public class BlueprintListFilters {

    private static final String SHARED_SERVICES_READY = "shared_services_ready";

    private static final String LAKEHOUSE_OPTIMIZER_STACK_NAME = "cloudera_lakehouse_optimizer";

    private static final String LAKEHOUSE_OPTIMIZER_NAME = "Lakehouse Optimizer";

    private static final String SPARK4 = "Spark4";

    @Inject
    private SupportedRuntimes supportedRuntimes;

    @Inject
    private EntitlementService entitlementService;

    public Predicate<BlueprintView> createFilter(boolean withSdx, String accountId) {
        boolean lakehouseOptimizerEnabled = entitlementService.isLakehouseOptimizerEnabled(accountId);
        boolean spark4Enabled = entitlementService.isCdpSpark4Enabled(accountId);
        return blueprint -> isDistroXDisplayed(blueprint) &&
                (withSdx || !isDatalakeBlueprint(blueprint)) &&
                !isHiddenByEntitlement(blueprint.getName(), blueprint.getStatus(), lakehouseOptimizerEnabled, spark4Enabled);
    }

    public boolean isDistroXDisplayed(BlueprintView blueprintView) {
        if (isDatalakeBlueprint(blueprintView)) {
            return true;
        }
        if (ResourceStatus.USER_MANAGED.equals(blueprintView.getStatus())) {
            return true;
        }
        return supportedRuntimes.isSupported(blueprintView.getStackVersion());
    }

    public boolean isDatalakeBlueprint(BlueprintView blueprintView) {
        if (blueprintView == null) {
            return false;
        }
        return isDatalakeBlueprint(blueprintView.getTags());
    }

    public boolean isDatalakeBlueprint(Blueprint blueprint) {
        if (blueprint == null) {
            return false;
        }
        return isDatalakeBlueprint(blueprint.getTags());
    }

    private boolean isDatalakeBlueprint(Json tags) {
        if (tags == null || tags.getMap() == null) {
            return false;
        }
        return Optional.ofNullable((Boolean) tags.getMap().get(SHARED_SERVICES_READY)).orElse(false);
    }

    public boolean isLakehouseOptimizer(BlueprintFile blueprintFile) {
        return blueprintFile.getStackName() != null
                && blueprintFile.getStackName().contains(LAKEHOUSE_OPTIMIZER_STACK_NAME);
    }

    public boolean isLakehouseOptimizer(String name) {
        return Strings.CI.contains(name, LAKEHOUSE_OPTIMIZER_NAME);
    }

    public boolean isSpark4(BlueprintFile blueprintFile) {
        return blueprintFile != null && isSpark4(blueprintFile.getName());
    }

    public boolean isSpark4(String name) {
        return Strings.CI.contains(name, SPARK4);
    }

    public boolean isHiddenByEntitlement(String name, ResourceStatus status, String accountId) {
        if (!isDefaultStatus(status)) {
            return false;
        }
        return isHiddenByEntitlement(name, status,
                entitlementService.isLakehouseOptimizerEnabled(accountId),
                entitlementService.isCdpSpark4Enabled(accountId));
    }

    public boolean isHiddenByEntitlement(BlueprintFile blueprintFile, String accountId) {
        return (!entitlementService.isLakehouseOptimizerEnabled(accountId) && isLakehouseOptimizer(blueprintFile))
                || (!entitlementService.isCdpSpark4Enabled(accountId) && isSpark4(blueprintFile.getName()));
    }

    public boolean isHiddenByEntitlement(String name, ResourceStatus status, boolean lakehouseOptimizerEnabled, boolean spark4Enabled) {
        if (!isDefaultStatus(status)) {
            return false;
        }
        return (!lakehouseOptimizerEnabled && isLakehouseOptimizer(name))
                || (!spark4Enabled && isSpark4(name));
    }

    private boolean isDefaultStatus(ResourceStatus status) {
        return status != null && status.isDefault();
    }
}
