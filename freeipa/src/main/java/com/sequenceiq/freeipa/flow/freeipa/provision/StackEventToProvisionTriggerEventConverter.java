package com.sequenceiq.freeipa.flow.freeipa.provision;

import com.sequenceiq.flow.core.PayloadConverter;
import com.sequenceiq.freeipa.flow.freeipa.provision.event.ProvisionTriggerEvent;
import com.sequenceiq.freeipa.flow.stack.StackEvent;

public class StackEventToProvisionTriggerEventConverter implements PayloadConverter<ProvisionTriggerEvent> {

    @Override
    public boolean canConvert(Class<?> sourceClass) {
        return StackEvent.class.isAssignableFrom(sourceClass);
    }

    @Override
    public ProvisionTriggerEvent convert(Object payload) {
        StackEvent source = (StackEvent) payload;
        return new ProvisionTriggerEvent(source.selector(), source.getResourceId(), null);
    }
}
