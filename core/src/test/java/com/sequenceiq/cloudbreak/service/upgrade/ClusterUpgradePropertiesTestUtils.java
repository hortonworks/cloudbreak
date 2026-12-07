package com.sequenceiq.cloudbreak.service.upgrade;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import com.sequenceiq.cloudbreak.cloud.model.ClouderaManagerProduct;
import com.sequenceiq.cloudbreak.cloud.model.ClouderaManagerRepo;
import com.sequenceiq.common.model.OsType;

public final class ClusterUpgradePropertiesTestUtils {

    private ClusterUpgradePropertiesTestUtils() {
    }

    public static ClusterUpgradeProperties withRuntimeVersion(String runtimeVersion) {
        return withRuntimeVersionAndFlags(runtimeVersion, false, true, false);
    }

    public static ClusterUpgradeProperties withFlags(boolean lockComponents, boolean rollingUpgradeEnabled, boolean replaceVms) {
        return withRuntimeVersionAndFlags("7.2.18", lockComponents, rollingUpgradeEnabled, replaceVms);
    }

    public static ClusterUpgradeProperties withRuntimeVersionAndFlags(String runtimeVersion, boolean lockComponents, boolean rollingUpgradeEnabled,
            boolean replaceVms) {
        return withCurrentAndTargetRuntime("7.2.17", runtimeVersion, lockComponents, rollingUpgradeEnabled, replaceVms);
    }

    public static ClusterUpgradeProperties withTargetRuntimeOnly(String targetRuntimeVersion) {
        return withCurrentAndTargetRuntime(null, targetRuntimeVersion, false, true, false);
    }

    public static ClusterUpgradeProperties withCurrentAndTargetRuntime(String currentRuntimeVersion, String targetRuntimeVersion,
            boolean lockComponents, boolean rollingUpgradeEnabled, boolean replaceVms) {
        return withCurrentAndTargetRuntime(currentRuntimeVersion, targetRuntimeVersion, "currentImageCatalogName", lockComponents,
                rollingUpgradeEnabled, replaceVms);
    }

    public static ClusterUpgradeProperties withCurrentAndTargetRuntime(String currentRuntimeVersion, String targetRuntimeVersion,
            String currentImageCatalogName, boolean lockComponents, boolean rollingUpgradeEnabled, boolean replaceVms) {
        ClusterUpgradeProperties.UpgradeRequestOptions options =
                new ClusterUpgradeProperties.UpgradeRequestOptions(replaceVms, lockComponents, rollingUpgradeEnabled);
        ClusterUpgradeProperties.CurrentImageUpgradeContext currentImage = new ClusterUpgradeProperties.CurrentImageUpgradeContext(
                "currentImageId",
                currentImageCatalogName,
                "imageCatalogUrl",
                currentRuntimeVersion,
                new HashMap<>(),
                new HashMap<>(),
                OsType.RHEL8,
                "redhat8",
                "x86_64",
                "2024-01-01",
                1L,
                "currentImageName",
                null,
                null);
        ClusterUpgradeProperties.TargetImageUpgradeContext targetImage = new ClusterUpgradeProperties.TargetImageUpgradeContext(
                "targetImageId",
                "imageCatalogName",
                "imageCatalogUrl",
                targetRuntimeVersion,
                targetRuntimeVersion,
                null,
                new HashMap<>(),
                new HashMap<>(),
                OsType.RHEL8,
                "redhat8",
                "x86_64",
                "2024-01-01",
                1L,
                "targetImageName",
                null,
                new HashMap<>(),
                null,
                null,
                null,
                null,
                null);
        return new ClusterUpgradeProperties(options, currentImage, targetImage);
    }

    public static ClusterUpgradeProperties withTargetProducts(String runtimeVersion, String imageVersion, OsType osType, String architecture,
            ClouderaManagerProduct cdhParcel, Set<ClouderaManagerProduct> parcels, ClouderaManagerRepo cmRepo) {
        ClusterUpgradeProperties properties = withRuntimeVersion(runtimeVersion);
        ClusterUpgradeProperties.TargetImageUpgradeContext targetImage = new ClusterUpgradeProperties.TargetImageUpgradeContext(
                "targetImageId", "imageCatalogName", "imageCatalogUrl", runtimeVersion, imageVersion, null,
                Map.of(), Map.of(), osType, osType.getOs(), architecture, "2024-01-01", 1L, "targetImageName",
                null, Map.of(), null, null, cdhParcel, parcels, cmRepo);
        return new ClusterUpgradeProperties(properties.options(), properties.currentImage(), targetImage);
    }

    public static ClusterUpgradeProperties withCurrentPackagesAndTargetRuntime(Map<String, String> currentPackageVersions, String targetImageId,
            String targetRuntimeVersion, String targetCdhBuildNumber) {
        ClusterUpgradeProperties properties = withRuntimeVersion(targetRuntimeVersion);
        ClusterUpgradeProperties.CurrentImageUpgradeContext current = properties.currentImage();
        ClusterUpgradeProperties.CurrentImageUpgradeContext currentImage = new ClusterUpgradeProperties.CurrentImageUpgradeContext(
                current.imageId(), current.catalogName(), current.catalogUrl(), current.runtimeVersion(), currentPackageVersions, current.tags(),
                current.osType(), current.os(), current.architecture(), current.date(), current.created(), current.imageName(), null, null);
        ClusterUpgradeProperties.TargetImageUpgradeContext targetImage = new ClusterUpgradeProperties.TargetImageUpgradeContext(
                targetImageId, "imageCatalogName", "imageCatalogUrl", targetRuntimeVersion, targetRuntimeVersion, targetCdhBuildNumber,
                Map.of(), Map.of(), OsType.RHEL8, "redhat8", "x86_64", "2024-01-01", 1L, "targetImageName",
                null, Map.of(), null, null, null, Set.of(), null);
        return new ClusterUpgradeProperties(properties.options(), currentImage, targetImage);
    }

    public static ClusterUpgradeProperties withPackageVersions(Map<String, String> currentPackageVersions, Map<String, String> targetPackageVersions,
            String targetRuntimeVersion) {
        ClusterUpgradeProperties properties = withRuntimeVersion(targetRuntimeVersion);
        ClusterUpgradeProperties.CurrentImageUpgradeContext current = properties.currentImage();
        ClusterUpgradeProperties.CurrentImageUpgradeContext currentImage = new ClusterUpgradeProperties.CurrentImageUpgradeContext(
                current.imageId(), current.catalogName(), current.catalogUrl(), current.runtimeVersion(), new HashMap<>(currentPackageVersions),
                current.tags(), current.osType(), current.os(), current.architecture(), current.date(), current.created(), current.imageName(),
                current.products(), current.clouderaManagerRepo());
        ClusterUpgradeProperties.TargetImageUpgradeContext target = properties.targetImage();
        ClusterUpgradeProperties.TargetImageUpgradeContext targetImage = new ClusterUpgradeProperties.TargetImageUpgradeContext(
                target.imageId(), target.catalogName(), target.catalogUrl(), target.runtimeVersion(), target.imageVersion(), target.cdhBuildNumber(),
                new HashMap<>(targetPackageVersions), target.tags(), target.osType(), target.os(), target.architecture(), target.date(), target.created(),
                target.imageName(), target.stackDetails(), target.repo(), target.preWarmParcelEntries(), target.preWarmCsd(), target.cdhParcel(),
                target.preWarmParcels(), target.clouderaManagerRepo());
        return new ClusterUpgradeProperties(properties.options(), currentImage, targetImage);
    }

    public static ClusterUpgradeProperties withCurrentProducts(ClusterUpgradeProperties properties, Set<ClouderaManagerProduct> currentProducts,
            ClouderaManagerRepo currentCmRepo) {
        ClusterUpgradeProperties.CurrentImageUpgradeContext current = properties.currentImage();
        ClusterUpgradeProperties.CurrentImageUpgradeContext currentImage = new ClusterUpgradeProperties.CurrentImageUpgradeContext(
                current.imageId(), current.catalogName(), current.catalogUrl(), current.runtimeVersion(), current.packageVersions(), current.tags(),
                current.osType(), current.os(), current.architecture(), current.date(), current.created(), current.imageName(),
                currentProducts, currentCmRepo);
        return new ClusterUpgradeProperties(properties.options(), currentImage, properties.targetImage());
    }

}
