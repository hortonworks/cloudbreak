package com.sequenceiq.cloudbreak.orchestrator.salt;

import java.io.IOException;

import jakarta.inject.Inject;

import org.springframework.stereotype.Component;

import com.sequenceiq.cloudbreak.util.CompressUtil;

/**
 * Decides which entries of the salt state zip are uploaded when only the states are redeployed.
 * <p>
 * Pillar data files reach the salt master with the bootstrap upload, and PillarSave then overwrites most of them with the per-cluster values.
 * The upload overwrites existing files, so shipping the classpath defaults again would reset those values until the next full pillar save,
 * while the callers of state redeployment only save their own pillar afterwards. The pillar top file is kept, because it belongs to the states
 * and decides which pillar files are included.
 * <p>
 * As a consequence, a state redeploy never delivers a new or changed pillar file, only the new pillar top file. Every pillar top entry for a file
 * that may be missing on an existing cluster must use include_if_exists, otherwise the pillar fails to render after the redeploy.
 */
@Component
class SaltStateUploadFilter {

    private static final String PILLAR_ROOT_ENTRY = "/pillar/";

    private static final String PILLAR_TOP_ENTRY = "/pillar/top.sls";

    @Inject
    private CompressUtil compressUtil;

    byte[] withoutPillarData(byte[] stateConfigZip) throws IOException {
        return compressUtil.filterCompressedContent(stateConfigZip, this::isUploadedOnStateRedeploy);
    }

    private boolean isUploadedOnStateRedeploy(String entryName) {
        return !entryName.startsWith(PILLAR_ROOT_ENTRY) || PILLAR_ROOT_ENTRY.equals(entryName) || PILLAR_TOP_ENTRY.equals(entryName);
    }
}
