package com.sequenceiq.freeipa.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import com.sequenceiq.freeipa.api.v1.freeipa.stack.model.image.Image;
import com.sequenceiq.freeipa.entity.Stack;
import com.sequenceiq.freeipa.service.image.ImageCatalogException;
import com.sequenceiq.freeipa.service.image.ImageNotFoundException;
import com.sequenceiq.freeipa.service.image.ImageService;

@ExtendWith(MockitoExtension.class)
public class HealthCheckAvailabilityCheckerTest {

    private static final String AVAILABLE_VERSION = "2.32.0";

    private static final String UNAVAILABLE_VERSION = "2.31.0";

    private static final String ACCOUNT_ID = "account-id";

    private static final String SCOPED_MIN_VERSION = "3.1.0.4-b2904";

    @InjectMocks
    private HealthCheckAvailabilityChecker underTest;

    @Mock
    private ImageService imageService;

    @Test
    public void testAvailable() {
        Stack stack = new Stack();
        setHealthCheckPackageVersion(stack, "0.1.1");

        stack.setAppVersion(AVAILABLE_VERSION);
        stack.setAccountId(ACCOUNT_ID);
        assertTrue(underTest.isCdpFreeIpaHeathAgentAvailable(stack));
    }

    @Test
    public void testUnavailableVersion() {
        Stack stack = new Stack();

        stack.setAppVersion(UNAVAILABLE_VERSION);
        stack.setAccountId(ACCOUNT_ID);
        assertFalse(underTest.isCdpFreeIpaHeathAgentAvailable(stack));
    }

    @Test
    public void testUnavailablePackageVersion() {
        Stack stack = new Stack();
        stack.setAppVersion(AVAILABLE_VERSION);
        stack.setAccountId(ACCOUNT_ID);

        setHealthCheckPackageVersion(stack, null);
        assertFalse(underTest.isCdpFreeIpaHeathAgentAvailable(stack));

        setHealthCheckPackageVersion(stack, "");
        assertFalse(underTest.isCdpFreeIpaHeathAgentAvailable(stack));
    }

    @Test
    public void testAppVersionIsBlank() {
        Stack stack = new Stack();
        assertFalse(underTest.isCdpFreeIpaHeathAgentAvailable(stack));

        stack.setAppVersion("");
        assertFalse(underTest.isCdpFreeIpaHeathAgentAvailable(stack));

        stack.setAppVersion(" ");
        assertFalse(underTest.isCdpFreeIpaHeathAgentAvailable(stack));
    }

    @ParameterizedTest(name = "agent {0} supports the load balancer: {1}")
    @CsvSource({
            "2.1.0.2-b2228, true",
            "2.1.0.2-b2228.el9, true",
            "3.1.0.4-b656.el8, true",
            "3.1.0.4-b656, true",
            "2.1.0.2-b2227, false",
            "0.1-20240222112618git0dd472a, false"
    })
    void testLoadBalancerSupportDependsOnTheAgentVersion(String agentVersion, boolean expected) {
        Stack stack = new Stack();
        setHealthCheckPackageVersion(stack, agentVersion);

        assertEquals(expected, underTest.isLoadBalancerSupported(stack));
    }

    @Test
    void testLoadBalancerNotSupportedWithoutTheAgent() {
        Stack stack = new Stack();
        setHealthCheckPackageVersion(stack, null);

        assertFalse(underTest.isLoadBalancerSupported(stack));
    }

    @Test
    void testLoadBalancerSupportPropagatesImageLookupErrors() {
        Stack stack = new Stack();
        when(imageService.getImageForStack(stack)).thenThrow(new ImageNotFoundException("not found"));

        assertThrows(ImageNotFoundException.class, () -> underTest.isLoadBalancerSupported(stack));
    }

    @ParameterizedTest(name = "agent {0} supports scoped health checks: {1}")
    @CsvSource({
            "3.1.0.4-b2904, true",
            "3.1.0.4-b2904.el8, true",
            "3.1.0.4-b2904.el9, true",
            "3.1.0.4-b3000.el9, true",
            "3.1.0.5-b10.el9, true",
            "3.1.0.5-b1, true",
            "3.2.0.0-b1, true",
            "4.0.0.1-b1, true",
            "3.1.0.4-b2903.el9, false",
            "3.1.0.4-b656.el9, false",
            "3.1.0.4-b656.el8, false",
            "3.1.0.4-b656, false",
            "3.1.0.3-b9999, false",
            "2.1.0.2-b2228, false",
            "0.1-20240222112618git0dd472a, false"
    })
    void testScopedHealthCheckSupportDependsOnTheAgentVersion(String agentVersion, boolean expected) {
        ReflectionTestUtils.setField(underTest, "scopedHealthCheckMinVersion", SCOPED_MIN_VERSION);
        Stack stack = new Stack();
        setHealthCheckPackageVersion(stack, agentVersion);

        assertEquals(expected, underTest.isScopedHealthCheckSupported(stack));
    }

    @ParameterizedTest(name = "agent version \"{0}\" does not support scoped health checks")
    @NullAndEmptySource
    @ValueSource(strings = {"  "})
    void testScopedHealthCheckNotSupportedWithoutAgentVersion(String agentVersion) {
        ReflectionTestUtils.setField(underTest, "scopedHealthCheckMinVersion", SCOPED_MIN_VERSION);
        Stack stack = new Stack();
        setHealthCheckPackageVersion(stack, agentVersion);

        assertFalse(underTest.isScopedHealthCheckSupported(stack));
    }

    @Test
    void testScopedHealthCheckNotSupportedWithoutImage() {
        ReflectionTestUtils.setField(underTest, "scopedHealthCheckMinVersion", SCOPED_MIN_VERSION);
        Stack stack = new Stack();
        when(imageService.getImageForStack(stack)).thenReturn(null);

        assertFalse(underTest.isScopedHealthCheckSupported(stack));
    }

    @Test
    void testScopedHealthCheckNotSupportedWhenTheImageIsNotFound() {
        ReflectionTestUtils.setField(underTest, "scopedHealthCheckMinVersion", SCOPED_MIN_VERSION);
        Stack stack = new Stack();
        when(imageService.getImageForStack(stack)).thenThrow(new ImageNotFoundException("not found"));

        assertFalse(underTest.isScopedHealthCheckSupported(stack));
    }

    @Test
    void testScopedHealthCheckNotSupportedWhenTheImageCatalogFails() {
        ReflectionTestUtils.setField(underTest, "scopedHealthCheckMinVersion", SCOPED_MIN_VERSION);
        Stack stack = new Stack();
        when(imageService.getImageForStack(stack)).thenThrow(new ImageCatalogException("catalog is unavailable"));

        assertFalse(underTest.isScopedHealthCheckSupported(stack));
    }

    @Test
    void testScopedHealthCheckSupportPropagatesUnexpectedErrors() {
        ReflectionTestUtils.setField(underTest, "scopedHealthCheckMinVersion", SCOPED_MIN_VERSION);
        Stack stack = new Stack();
        when(imageService.getImageForStack(stack)).thenThrow(new IllegalStateException("bug"));

        assertThrows(IllegalStateException.class, () -> underTest.isScopedHealthCheckSupported(stack));
    }

    @ParameterizedTest(name = "minimum version \"{0}\" disables scoped health checks")
    @NullAndEmptySource
    @ValueSource(strings = {"  "})
    void testScopedHealthCheckNotSupportedWithoutMinimumVersionAndTheImageIsNotLookedUp(String minimumVersion) {
        ReflectionTestUtils.setField(underTest, "scopedHealthCheckMinVersion", minimumVersion);

        assertFalse(underTest.isScopedHealthCheckSupported(new Stack()));

        verifyNoInteractions(imageService);
    }

    private void setHealthCheckPackageVersion(Stack stack, String version) {
        Image image = mock(Image.class);
        when(imageService.getImageForStack(stack)).thenReturn(image);
        Map<String, String> packageVersions = new HashMap<>();
        when(image.getPackageVersions()).thenReturn(packageVersions);
        if (version != null) {
            packageVersions.put(HealthCheckAvailabilityChecker.HEALTH_CHECK_PACKAGE_NAME, version);
        }
    }
}