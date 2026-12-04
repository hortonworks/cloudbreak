package com.sequenceiq.cloudbreak.core.flow2.chain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.Queue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.sequenceiq.cloudbreak.common.database.TargetMajorVersion;
import com.sequenceiq.cloudbreak.common.event.Selectable;
import com.sequenceiq.cloudbreak.common.json.JsonUtil;
import com.sequenceiq.cloudbreak.core.flow2.cluster.rds.upgrade.UpgradeRdsEvent;
import com.sequenceiq.cloudbreak.core.flow2.cluster.rds.upgrade.validation.ValidateRdsUpgradeEvent;
import com.sequenceiq.cloudbreak.core.flow2.cluster.salt.update.SaltUpdateEvent;
import com.sequenceiq.cloudbreak.core.flow2.event.RdsUpgradeChainTriggerEvent;
import com.sequenceiq.cloudbreak.reactor.api.event.cluster.upgrade.rds.UpgradeRdsTriggerRequest;
import com.sequenceiq.cloudbreak.reactor.api.event.cluster.upgrade.rds.UpgradeRdsUpgradeDatabaseServerRequest;
import com.sequenceiq.cloudbreak.reactor.api.event.cluster.upgrade.rds.validation.ValidateRdsUpgradeTriggerRequest;

class UpgradeRdsFlowEventChainFactoryTest {

    private static final Long STACK_ID = 1L;

    private static final String BACKUP_LOCATION = "abfs://backup";

    private static final String BACKUP_INSTANCE_PROFILE = "instanceProfile";

    private final UpgradeRdsFlowEventChainFactory underTest = new UpgradeRdsFlowEventChainFactory();

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void testCreateFlowTriggerEventQueuePassesParametersToTheFlows(boolean forced) {
        RdsUpgradeChainTriggerEvent triggerEvent = new RdsUpgradeChainTriggerEvent(FlowChainTriggers.UPGRADE_RDS_CHAIN_TRIGGER_EVENT, STACK_ID,
                TargetMajorVersion.VERSION17, BACKUP_LOCATION, BACKUP_INSTANCE_PROFILE, forced);

        Queue<Selectable> flowQueue = underTest.createFlowTriggerEventQueue(triggerEvent).getQueue();

        assertEquals(3, flowQueue.size());
        assertEquals(SaltUpdateEvent.SALT_UPDATE_EVENT.event(), flowQueue.remove().selector());
        ValidateRdsUpgradeTriggerRequest validateTrigger = assertInstanceOf(ValidateRdsUpgradeTriggerRequest.class, flowQueue.remove());
        assertEquals(ValidateRdsUpgradeEvent.VALIDATE_RDS_UPGRADE_EVENT.event(), validateTrigger.selector());
        assertEquals(TargetMajorVersion.VERSION17, validateTrigger.getVersion());
        assertEquals(forced, validateTrigger.isForced());
        UpgradeRdsTriggerRequest upgradeTrigger = assertInstanceOf(UpgradeRdsTriggerRequest.class, flowQueue.remove());
        assertEquals(UpgradeRdsEvent.UPGRADE_RDS_EVENT.event(), upgradeTrigger.selector());
        assertEquals(TargetMajorVersion.VERSION17, upgradeTrigger.getVersion());
        assertEquals(BACKUP_LOCATION, upgradeTrigger.getBackupLocation());
        assertEquals(BACKUP_INSTANCE_PROFILE, upgradeTrigger.getBackupInstanceProfile());
        assertEquals(forced, upgradeTrigger.isForced());
    }

    @Test
    void testForcedSurvivesJsonRoundTrip() throws IOException {
        RdsUpgradeChainTriggerEvent triggerEvent = new RdsUpgradeChainTriggerEvent(FlowChainTriggers.UPGRADE_RDS_CHAIN_TRIGGER_EVENT, STACK_ID,
                TargetMajorVersion.VERSION17, BACKUP_LOCATION, BACKUP_INSTANCE_PROFILE, true);
        UpgradeRdsUpgradeDatabaseServerRequest upgradeRequest = new UpgradeRdsUpgradeDatabaseServerRequest(STACK_ID, TargetMajorVersion.VERSION17, true);

        assertTrue(JsonUtil.readValue(JsonUtil.writeValueAsString(triggerEvent), RdsUpgradeChainTriggerEvent.class).isForced());
        assertTrue(JsonUtil.readValue(JsonUtil.writeValueAsString(upgradeRequest), UpgradeRdsUpgradeDatabaseServerRequest.class).isForced());
    }

    @Test
    void testEventsPersistedBeforeForcedExistedDeserializeAsNotForced() throws IOException {
        String legacyTriggerEvent = withoutForcedProperty(JsonUtil.writeValueAsString(new RdsUpgradeChainTriggerEvent(
                FlowChainTriggers.UPGRADE_RDS_CHAIN_TRIGGER_EVENT, STACK_ID, TargetMajorVersion.VERSION17, BACKUP_LOCATION, BACKUP_INSTANCE_PROFILE, true)));
        String legacyUpgradeRequest = withoutForcedProperty(JsonUtil.writeValueAsString(
                new UpgradeRdsUpgradeDatabaseServerRequest(STACK_ID, TargetMajorVersion.VERSION17, true)));

        RdsUpgradeChainTriggerEvent triggerEvent = JsonUtil.readValue(legacyTriggerEvent, RdsUpgradeChainTriggerEvent.class);
        UpgradeRdsUpgradeDatabaseServerRequest upgradeRequest = JsonUtil.readValue(legacyUpgradeRequest, UpgradeRdsUpgradeDatabaseServerRequest.class);

        assertEquals(TargetMajorVersion.VERSION17, triggerEvent.getVersion());
        assertEquals(BACKUP_LOCATION, triggerEvent.getBackupLocation());
        assertFalse(triggerEvent.isForced());
        assertFalse(upgradeRequest.isForced());
    }

    private String withoutForcedProperty(String json) {
        String withoutForced = json.replace(",\"forced\":true", "").replace("\"forced\":true,", "");
        assertFalse(withoutForced.contains("forced"));
        return withoutForced;
    }
}
