package com.sequenceiq.freeipa.flow.freeipa.prepareupgrade.handler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.cloudbreak.cloud.context.CloudContext;
import com.sequenceiq.cloudbreak.cloud.exception.LoadBalancerPermissionMissingException;
import com.sequenceiq.cloudbreak.cloud.model.CloudCredential;
import com.sequenceiq.cloudbreak.cloud.model.CloudStack;
import com.sequenceiq.cloudbreak.common.event.Selectable;
import com.sequenceiq.cloudbreak.eventbus.Event;
import com.sequenceiq.flow.reactor.api.handler.HandlerEvent;
import com.sequenceiq.freeipa.flow.freeipa.prepareupgrade.event.PrepareUpgradeFailureEvent;
import com.sequenceiq.freeipa.flow.freeipa.prepareupgrade.event.PrepareUpgradeLbProvisionRequest;
import com.sequenceiq.freeipa.flow.freeipa.prepareupgrade.event.PrepareUpgradeLbProvisionSuccess;
import com.sequenceiq.freeipa.service.loadbalancer.FreeIpaLoadBalancerCreationService;

@ExtendWith(MockitoExtension.class)
class PrepareUpgradeLbProvisionHandlerTest {

    private static final Long STACK_ID = 1L;

    @Mock
    private FreeIpaLoadBalancerCreationService freeIpaLoadBalancerCreationService;

    @InjectMocks
    private PrepareUpgradeLbProvisionHandler underTest;

    @Test
    void testDoAcceptCreatesTemporaryLoadBalancer() throws Exception {
        Selectable result = underTest.doAccept(new HandlerEvent<>(Event.wrap(createRequest())));

        assertInstanceOf(PrepareUpgradeLbProvisionSuccess.class, result);
        assertEquals(STACK_ID, result.getResourceId());
        verify(freeIpaLoadBalancerCreationService).createLoadBalancer(any());
    }

    @Test
    void testDoAcceptFailsWhenCrossZonePermissionIsMissing() throws Exception {
        LoadBalancerPermissionMissingException permissionMissing = new LoadBalancerPermissionMissingException("permission missing",
                new RuntimeException("AccessDenied"));
        doThrow(permissionMissing).when(freeIpaLoadBalancerCreationService).createLoadBalancer(any());

        Selectable result = underTest.doAccept(new HandlerEvent<>(Event.wrap(createRequest())));

        PrepareUpgradeFailureEvent failureEvent = assertInstanceOf(PrepareUpgradeFailureEvent.class, result);
        assertSame(permissionMissing, failureEvent.getException());
    }

    private PrepareUpgradeLbProvisionRequest createRequest() {
        return new PrepareUpgradeLbProvisionRequest(STACK_ID, mock(CloudContext.class), mock(CloudCredential.class), mock(CloudStack.class));
    }
}
