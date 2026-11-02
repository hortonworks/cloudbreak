package com.sequenceiq.freeipa.service.loadbalancer;

import static com.sequenceiq.environment.environment.dto.FreeIpaLoadBalancerType.INTERNAL_NLB;
import static com.sequenceiq.environment.environment.dto.FreeIpaLoadBalancerType.NONE;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import com.sequenceiq.freeipa.entity.Stack;
import com.sequenceiq.freeipa.service.stack.StackService;
import com.sequenceiq.freeipa.util.HealthCheckAvailabilityChecker;

@ExtendWith(MockitoExtension.class)
class FreeIpaLoadBalancerProvisionConditionTest {

    private static final long STACK_ID = 1L;

    private static final Set<String> SUPPORTED_VARIANTS = Set.of("AZURE", "GCP", "AWS_NATIVE");

    @InjectMocks
    private FreeIpaLoadBalancerProvisionCondition underTest;

    @Mock
    private StackService stackService;

    @Mock
    private Stack stack;

    @Mock
    private HealthCheckAvailabilityChecker healthCheckAvailabilityChecker;

    @BeforeEach
    void before() {
        ReflectionTestUtils.setField(underTest, "supportedVariants", SUPPORTED_VARIANTS);
        when(stackService.getStackById(STACK_ID)).thenReturn(stack);
    }

    @Test
    void testLoadBalancerProvisionEnabledShouldReturnTrue() {
        when(stack.getPlatformvariant()).thenReturn("AZURE");
        when(healthCheckAvailabilityChecker.isLoadBalancerSupported(stack)).thenReturn(true);

        assertTrue(underTest.loadBalancerProvisionEnabled(STACK_ID, INTERNAL_NLB));
    }

    @Test
    void testHealthAgentVersionNotSupportedShouldReturnFalse() {
        when(stack.getPlatformvariant()).thenReturn("AZURE");
        when(healthCheckAvailabilityChecker.isLoadBalancerSupported(stack)).thenReturn(false);

        assertFalse(underTest.loadBalancerProvisionEnabled(STACK_ID, INTERNAL_NLB));
    }

    @Test
    void testLoadBalancerProvisionEnabledShouldReturnFalseWhenTheVariantIsNotSupported() {
        when(stack.getPlatformvariant()).thenReturn("AWS");

        assertFalse(underTest.loadBalancerProvisionEnabled(STACK_ID, INTERNAL_NLB));
    }

    @Test
    void testLoadBalancerProvisionEnabledShouldReturnFalseWhenLoadBalancerTypeDisabled() {
        when(stack.getPlatformvariant()).thenReturn("AZURE");

        assertFalse(underTest.loadBalancerProvisionEnabled(STACK_ID, NONE));
    }

}
