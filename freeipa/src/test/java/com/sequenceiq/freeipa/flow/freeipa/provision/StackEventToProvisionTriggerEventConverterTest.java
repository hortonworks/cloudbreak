package com.sequenceiq.freeipa.flow.freeipa.provision;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.sequenceiq.freeipa.flow.freeipa.provision.event.ProvisionTriggerEvent;
import com.sequenceiq.freeipa.flow.stack.StackEvent;

class StackEventToProvisionTriggerEventConverterTest {

    private final StackEventToProvisionTriggerEventConverter underTest = new StackEventToProvisionTriggerEventConverter();

    @Test
    void canConvertPlainStackEvent() {
        assertThat(underTest.canConvert(StackEvent.class)).isTrue();
    }

    @Test
    void convertKeepsResourceIdAndCarriesNoSchedule() {
        ProvisionTriggerEvent result = underTest.convert(new StackEvent("PROVISION_TRIGGER_EVENT", 7L));

        assertThat(result.getResourceId()).isEqualTo(7L);
        assertThat(result.getMaintenanceWindowSchedule()).isNull();
    }
}
