package com.sequenceiq.cloudbreak.service.upgrade.image;

import static com.sequenceiq.common.model.OsType.CENTOS7;
import static com.sequenceiq.common.model.OsType.RHEL8;
import static com.sequenceiq.common.model.OsType.RHEL9;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.Collections;
import java.util.Map;
import java.util.Set;

import jakarta.ws.rs.ProcessingException;
import jakarta.ws.rs.core.Response;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.cloudbreak.cloud.model.ClouderaManagerProduct;
import com.sequenceiq.cloudbreak.cloud.model.ClouderaManagerRepo;
import com.sequenceiq.cloudbreak.cloud.model.catalog.Image;
import com.sequenceiq.cloudbreak.common.exception.BadRequestException;
import com.sequenceiq.cloudbreak.common.exception.CloudbreakServiceException;
import com.sequenceiq.cloudbreak.service.CloudbreakRuntimeException;
import com.sequenceiq.cloudbreak.service.parcel.ClouderaManagerProductTransformer;
import com.sequenceiq.cloudbreak.service.parcel.ParcelAvailabilityRetrievalService;
import com.sequenceiq.common.model.Architecture;
import com.sequenceiq.common.model.OsType;

@ExtendWith(MockitoExtension.class)
class OsChangeServiceTest {

    private static final int HTTP_OK = 200;

    private static final int HTTP_NOT_FOUND = 404;

    private static final String PRE_WARM_PARCEL_NAME = "CFM";

    @InjectMocks
    private OsChangeService underTest;

    @Mock
    private ParcelAvailabilityRetrievalService parcelAvailabilityRetrievalService;

    @Mock
    private ClouderaManagerProductTransformer clouderaManagerProductTransformer;

    @Test
    void rejectsMalformedRequestedRepoUrlWithClearMessage() {
        assertThatThrownBy(() -> underTest.updateRepoUrlForOs("https://bad host/redhat9/yum/", OsType.RHEL8, "x86_64"))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("Invalid repository URL");
    }

    @ParameterizedTest
    @CsvSource({
            "redhat9, RHEL8, x86_64, redhat8",
            "redhat8, RHEL9, x86_64, redhat9",
            "redhat9arm64, RHEL8, arm64, redhat8arm64",
            "redhat8arm64, RHEL9, arm64, redhat9arm64",
            "redhat8, RHEL8, x86_64, redhat8",
            "redhat9, RHEL8, , redhat8"
    })
    void alignsRepositoryPathWithRequestedOs(String sourcePath, OsType targetOs, String architecture, String targetPath) {
        String sourceUrl = "https://build/cfm/" + sourcePath + "/yum/tars/parcel/NIFI.jar?source=/redhat9/yum/";

        String result = underTest.updateRepoUrlForOs(sourceUrl, targetOs, architecture);

        assertEquals("https://build/cfm/" + targetPath + "/yum/tars/parcel/NIFI.jar?source=/redhat9/yum/", result);
        verifyNoInteractions(parcelAvailabilityRetrievalService, clouderaManagerProductTransformer);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"https://build/cdh/parcels/", "https://build/redhat9/custom/yum/NIFI.jar", "https://redhat9/yum/NIFI.jar"})
    void preservesUrlsWithoutAnOsSpecificRepositoryPath(String url) {
        assertEquals(url, underTest.updateRepoUrlForOs(url, RHEL8, Architecture.X86_64.getName()));
        verifyNoInteractions(parcelAvailabilityRetrievalService, clouderaManagerProductTransformer);
    }

    @Test
    void testIsOsChangePermittedShouldReturnTrueWhenTheCurrentOsIsRhel8AndTheTargetIsRhel9AndTheArchIsX86() {
        Image targetImage = createTargetImage(RHEL9);
        Response response = mock(Response.class);
        when(parcelAvailabilityRetrievalService.getHeadResponseForParcel(anyString())).thenReturn(response);
        when(response.getStatus()).thenReturn(HTTP_OK);

        boolean actual = underTest.isOsChangePermitted(targetImage, RHEL8, Set.of(RHEL8), Architecture.X86_64.getName(), Collections.emptyMap());

        assertTrue(actual);
        verify(parcelAvailabilityRetrievalService, times(1)).getHeadResponseForParcel(anyString());
        verifyNoInteractions(clouderaManagerProductTransformer);
    }

    @Test
    void testIsOsChangePermittedShouldReturnTrueWhenTheCurrentOsIsRhel8AndTheTargetIsRhel9AndTheArchIsX86AndThereArePreWarmParcels() {
        Image targetImage = createTargetImage(RHEL9);
        Response response = mock(Response.class);
        when(clouderaManagerProductTransformer.transform(targetImage, false, true)).thenReturn(Set.of(createCmProduct(RHEL9, false)));
        when(parcelAvailabilityRetrievalService.getHeadResponseForParcel("https://archive.cloudera.com/p/cm-public/7.12.0.400-57266911/redhat8/yum/"))
                .thenReturn(response);
        when(parcelAvailabilityRetrievalService.getHeadResponseForParcel("https://archive.cloudera.com/p/cfm2/2.2.7.1200/redhat8/yum/tars/parcel/"))
                .thenReturn(response);
        when(response.getStatus()).thenReturn(HTTP_OK);

        boolean actual = underTest.isOsChangePermitted(targetImage, RHEL8, Set.of(RHEL8), Architecture.X86_64.getName(), Map.of(PRE_WARM_PARCEL_NAME, "123"));

        assertTrue(actual);
        verify(parcelAvailabilityRetrievalService, times(2)).getHeadResponseForParcel(anyString());
    }

    @Test
    void testIsOsChangePermittedShouldReturnTrueWhenTheCurrentOsIsRhel8AndTheTargetIsRhel9AndTheArchIsX86AndThereAreOsIndependentPreWarmParcels() {
        Image targetImage = createTargetImage(RHEL9);
        Response response = mock(Response.class);
        ClouderaManagerProduct parcel = new ClouderaManagerProduct()
                .withName(PRE_WARM_PARCEL_NAME)
                .withParcel("https://archive.cloudera.com/p/csa/1.16.1.0/parcels");
        when(clouderaManagerProductTransformer.transform(targetImage, false, true)).thenReturn(Set.of(parcel));
        when(parcelAvailabilityRetrievalService.getHeadResponseForParcel("https://archive.cloudera.com/p/cm-public/7.12.0.400-57266911/redhat8/yum/"))
                .thenReturn(response);
        when(response.getStatus()).thenReturn(HTTP_OK);

        boolean actual = underTest.isOsChangePermitted(targetImage, RHEL8, Set.of(RHEL8), Architecture.X86_64.getName(), Map.of(PRE_WARM_PARCEL_NAME, "123"));

        assertTrue(actual);
        verify(parcelAvailabilityRetrievalService, times(1)).getHeadResponseForParcel(anyString());
    }

    @Test
    void testIsOsChangePermittedShouldReturnTrueWhenTheCurrentOsIsRhel8AndTheTargetIsRhel9AndTheArchIsArm64() {
        Image targetImage = Image.builder()
                .withOs(RHEL9.getOs())
                .withOsType(RHEL9.getOsType())
                .withRepo(Map.of(RHEL9.getOsType(), "http://build/75731052/cm7/7.13.2.0/redhat9arm64/yum/"))
                .build();
        Response response = mock(Response.class);
        when(parcelAvailabilityRetrievalService.getHeadResponseForParcel(anyString())).thenReturn(response);
        when(response.getStatus()).thenReturn(HTTP_OK);

        boolean actual = underTest.isOsChangePermitted(targetImage, RHEL8, Set.of(RHEL8), Architecture.ARM64.getName(), Collections.emptyMap());

        assertTrue(actual);
    }

    @Test
    void testIsOsChangePermittedShouldReturnTrueWhenTheCurrentOsIsCentos7AndTheTargetIsRhel8() {
        Image targetImage = createTargetImage(RHEL8);
        Response response = mock(Response.class);
        when(parcelAvailabilityRetrievalService.getHeadResponseForParcel(anyString())).thenReturn(response);
        when(response.getStatus()).thenReturn(HTTP_OK);

        boolean actual = underTest.isOsChangePermitted(targetImage, CENTOS7, Set.of(CENTOS7), Architecture.X86_64.getName(), Collections.emptyMap());

        assertTrue(actual);
    }

    @Test
    void testIsOsChangePermittedShouldReturnFalseWhenTheCurrentOsIsCentos7AndTheTargetIsRhel9() {
        Image targetImage = createTargetImage(RHEL9);

        boolean actual = underTest.isOsChangePermitted(targetImage, CENTOS7, Set.of(OsType.CENTOS7), Architecture.X86_64.getName(), Collections.emptyMap());

        assertFalse(actual);
        verifyNoInteractions(parcelAvailabilityRetrievalService);
    }

    @Test
    void testIsOsChangePermittedShouldReturnFalseWhenTheCurrentOsIsRhel8AndTheTargetIsRhel9AndTheUpdatedRepoIsNotAvailable() {
        Image targetImage = createTargetImage(RHEL9);
        Response response = mock(Response.class);
        when(parcelAvailabilityRetrievalService.getHeadResponseForParcel(anyString())).thenReturn(response);
        when(response.getStatus()).thenReturn(HTTP_NOT_FOUND);

        boolean actual = underTest.isOsChangePermitted(targetImage, RHEL8, Set.of(RHEL8), Architecture.X86_64.getName(), Collections.emptyMap());

        assertFalse(actual);
    }

    @Test
    void testIsOsChangePermittedShouldReturnFalseWhenTheCmRepoUrlIsCorrupted() {
        Image targetImage = Image.builder()
                .withOs(RHEL9.getOs())
                .withOsType(RHEL9.getOsType())
                .withRepo(Map.of(RHEL9.getOsType(), "http://build/75731052/cm7/7.13.2.0/yum/"))
                .build();

        boolean actual = underTest.isOsChangePermitted(targetImage, RHEL8, Set.of(RHEL8), Architecture.X86_64.getName(), Collections.emptyMap());

        assertFalse(actual);
        verifyNoInteractions(parcelAvailabilityRetrievalService);
    }

    @Test
    void testIsOsChangePermittedShouldReturnFalseWhenClusterIsUsingMultipleOSTypes() {
        Image targetImage = createTargetImage(RHEL9);

        boolean actual = underTest.isOsChangePermitted(targetImage, RHEL8, Set.of(CENTOS7, RHEL8), Architecture.X86_64.getName(), Collections.emptyMap());

        assertFalse(actual);
        verifyNoInteractions(parcelAvailabilityRetrievalService);
    }

    @Test
    void testUpdateCmRepoInCaseOfOsChangeShouldReturnTheUpdatedUrls() {
        String targetRepoUrl = "https://archive.cloudera.com/p/cm-public/7.12.0.400-57266911/redhat9/yum/";
        String targetGpgKeyUrl = "https://archive.cloudera.com/p/cm-public/7.12.0.400-57266911/redhat9/yum/RPM-GPG-KEY-cloudera";
        ClouderaManagerRepo clouderaManagerRepo = new ClouderaManagerRepo()
                .withBaseUrl(targetRepoUrl)
                .withGpgKeyUrl(targetGpgKeyUrl);

        ClouderaManagerRepo actual = underTest.updateCmRepoInCaseOfOsChange(clouderaManagerRepo, RHEL8, RHEL9, Architecture.X86_64.getName());

        assertEquals("https://archive.cloudera.com/p/cm-public/7.12.0.400-57266911/redhat8/yum/", actual.getBaseUrl());
        assertEquals("https://archive.cloudera.com/p/cm-public/7.12.0.400-57266911/redhat8/yum/RPM-GPG-KEY-cloudera", actual.getGpgKeyUrl());
    }

    @Test
    void testUpdateCmRepoInCaseOfOsChangeShouldReturnTheUpdatedUrlsWhenTheArchIsArm64() {
        String targetRepoUrl = "https://archive.cloudera.com/p/cm-public/7.12.0.400-57266911/redhat9arm64/yum/";
        String targetGpgKeyUrl = "https://archive.cloudera.com/p/cm-public/7.12.0.400-57266911/redhat9arm64/yum/RPM-GPG-KEY-cloudera";
        ClouderaManagerRepo clouderaManagerRepo = new ClouderaManagerRepo()
                .withBaseUrl(targetRepoUrl)
                .withGpgKeyUrl(targetGpgKeyUrl);

        ClouderaManagerRepo actual = underTest.updateCmRepoInCaseOfOsChange(clouderaManagerRepo, RHEL8, RHEL9, Architecture.ARM64.getName());

        assertEquals("https://archive.cloudera.com/p/cm-public/7.12.0.400-57266911/redhat8arm64/yum/", actual.getBaseUrl());
        assertEquals("https://archive.cloudera.com/p/cm-public/7.12.0.400-57266911/redhat8arm64/yum/RPM-GPG-KEY-cloudera", actual.getGpgKeyUrl());
    }

    @Test
    void testUpdateCmRepoInCaseOfOsChangeShouldReturnTheTargetUrlWhenTheUrlIsNotInTheExpectedFormat() {
        String targetRepoUrl = "https://archive.cloudera.com/p/cm-public/7.12.0.400-57266911/redhat9";
        String targetGpgKeyUrl = "https://archive.cloudera.com/p/cm-public/7.12.0.400-57266911/redhat9/yum/RPM-GPG-KEY-cloudera";
        ClouderaManagerRepo clouderaManagerRepo = new ClouderaManagerRepo()
                .withBaseUrl(targetRepoUrl)
                .withGpgKeyUrl(targetGpgKeyUrl);

        String errorMessage = assertThrows(CloudbreakRuntimeException.class,
                () -> underTest.updateCmRepoInCaseOfOsChange(clouderaManagerRepo, RHEL8, RHEL9, Architecture.X86_64.getName())).getMessage();

        assertEquals("Failed to update the CM repo URL with the current OS", errorMessage);
    }

    @Test
    void testUpdateCmRepoInCaseOfOsChangeShouldReturnTheTargetUrlWhenTheOsChangeIsNotSupported() {
        String targetRepoUrl = "https://archive.cloudera.com/p/cm-public/7.12.0.400-57266911/redhat9/yum/";
        String targetGpgKeyUrl = "https://archive.cloudera.com/p/cm-public/7.12.0.400-57266911/redhat9/yum/RPM-GPG-KEY-cloudera";
        ClouderaManagerRepo clouderaManagerRepo = new ClouderaManagerRepo()
                .withBaseUrl(targetRepoUrl)
                .withGpgKeyUrl(targetGpgKeyUrl);

        ClouderaManagerRepo actual = underTest.updateCmRepoInCaseOfOsChange(clouderaManagerRepo, CENTOS7, RHEL9, Architecture.X86_64.getName());

        assertEquals(targetRepoUrl, actual.getBaseUrl());
        assertEquals(targetGpgKeyUrl, actual.getGpgKeyUrl());
    }

    @Test
    void testUpdateCmRepoInCaseOfOsChangeShouldReturnTheTargetUrlWhenTheOriginalOsIsNull() {
        String targetRepoUrl = "https://archive.cloudera.com/p/cm-public/7.12.0.400-57266911/redhat9/yum/";
        String targetGpgKeyUrl = "https://archive.cloudera.com/p/cm-public/7.12.0.400-57266911/redhat9/yum/RPM-GPG-KEY-cloudera";
        ClouderaManagerRepo clouderaManagerRepo = new ClouderaManagerRepo()
                .withBaseUrl(targetRepoUrl)
                .withGpgKeyUrl(targetGpgKeyUrl);

        ClouderaManagerRepo actual = underTest.updateCmRepoInCaseOfOsChange(clouderaManagerRepo, null, RHEL9, Architecture.X86_64.getName());

        assertEquals(targetRepoUrl, actual.getBaseUrl());
        assertEquals(targetGpgKeyUrl, actual.getGpgKeyUrl());
    }

    @Test
    void testUpdatePreWarmParcelUrlInCaseOfOsChangeShouldReturnTheUpdatedUrls() {
        ClouderaManagerProduct cmProduct1 = createCmProduct(RHEL9, true);
        ClouderaManagerProduct cmProduct2 = createCmProduct(RHEL9, false);

        Set<ClouderaManagerProduct> actual = underTest.updatePreWarmParcelUrlInCaseOfOsChange(Set.of(cmProduct1, cmProduct2), RHEL8, RHEL9,
                Architecture.X86_64.getName());

        assertTrue(actual.stream().anyMatch(product ->
                product.getName().equals(cmProduct1.getName()) && product.getParcel().equals(cmProduct1.getParcel())));
        assertTrue(actual.stream().anyMatch(product ->
                product.getName().equals(cmProduct2.getName()) && product.getParcel()
                        .equals("https://archive.cloudera.com/p/cfm2/2.2.7.1200/redhat8/yum/tars/parcel")));

    }

    @Test
    void testUpdatePreWarmParcelUrlInCaseOfOsChangeShouldReturnTheOriginalUrlsWhenThereIsNoOsChange() {
        ClouderaManagerProduct cmProduct1 = createCmProduct(RHEL9, true);
        ClouderaManagerProduct cmProduct2 = createCmProduct(RHEL9, false);

        Set<ClouderaManagerProduct> actual = underTest.updatePreWarmParcelUrlInCaseOfOsChange(Set.of(cmProduct1, cmProduct2), RHEL8, RHEL8,
                Architecture.X86_64.getName());

        assertTrue(actual.stream().anyMatch(product ->
                product.getName().equals(cmProduct1.getName()) && product.getParcel().equals(cmProduct1.getParcel())));
        assertTrue(actual.stream().anyMatch(product ->
                product.getName().equals(cmProduct2.getName()) && product.getParcel().equals(cmProduct2.getParcel())));

    }

    @Test
    void testUpdatePreWarmParcelUrlInCaseOfOsChangeShouldThrowsExceptionWhenTheUrlIsNotInTheRightFormat() {
        ClouderaManagerProduct cmProduct1 = createCmProduct(RHEL9, true);
        ClouderaManagerProduct cmProduct2 = createCmProduct(RHEL9, false);
        cmProduct2.setParcel("https://archive.cloudera.com/p/cfm2/2.2.7.1200/redhat9/asd/yum/tars/parcel");

        String errorMessage = assertThrows(CloudbreakRuntimeException.class,
                () -> underTest.updatePreWarmParcelUrlInCaseOfOsChange(Set.of(cmProduct1, cmProduct2), RHEL8, RHEL9,
                        Architecture.X86_64.getName())).getMessage();

        assertEquals("Failed to update the pre-warm parcel URL with the current OS", errorMessage);
    }

    @Test
    void testIsOsChangePermittedShouldThrowWhenDnsResolutionFails() {
        Image targetImage = createTargetImage(RHEL9);
        when(parcelAvailabilityRetrievalService.getHeadResponseForParcel(anyString()))
                .thenThrow(new ProcessingException(new UnknownHostException("cloudera-build-3.gce.cloudera.com")));

        assertThatThrownBy(() -> underTest.isOsChangePermitted(targetImage, RHEL8, Set.of(RHEL8), Architecture.X86_64.getName(), Collections.emptyMap()))
                .isInstanceOf(CloudbreakServiceException.class)
                .hasMessageContaining("Could not verify repository availability")
                .hasMessageContaining("Please retry the upgrade");
    }

    @Test
    void testIsOsChangePermittedShouldThrowWhenConnectionRefused() {
        Image targetImage = createTargetImage(RHEL9);
        when(parcelAvailabilityRetrievalService.getHeadResponseForParcel(anyString()))
                .thenThrow(new ProcessingException(new ConnectException("Connection refused")));

        assertThatThrownBy(() -> underTest.isOsChangePermitted(targetImage, RHEL8, Set.of(RHEL8), Architecture.X86_64.getName(), Collections.emptyMap()))
                .isInstanceOf(CloudbreakServiceException.class)
                .hasMessageContaining("Could not verify repository availability");
    }

    @Test
    void testIsOsChangePermittedShouldThrowWhenSocketTimesOut() {
        Image targetImage = createTargetImage(RHEL9);
        when(parcelAvailabilityRetrievalService.getHeadResponseForParcel(anyString()))
                .thenThrow(new ProcessingException(new SocketTimeoutException("Read timed out")));

        assertThatThrownBy(() -> underTest.isOsChangePermitted(targetImage, RHEL8, Set.of(RHEL8), Architecture.X86_64.getName(), Collections.emptyMap()))
                .isInstanceOf(CloudbreakServiceException.class)
                .hasMessageContaining("Could not verify repository availability");
    }

    @Test
    void testIsOsChangePermittedShouldReturnFalseWhenNonNetworkExceptionOccurs() {
        Image targetImage = createTargetImage(RHEL9);
        when(parcelAvailabilityRetrievalService.getHeadResponseForParcel(anyString()))
                .thenThrow(new ProcessingException("Non-network error", new IllegalStateException("unexpected")));

        boolean actual = underTest.isOsChangePermitted(targetImage, RHEL8, Set.of(RHEL8), Architecture.X86_64.getName(), Collections.emptyMap());

        assertFalse(actual);
    }

    private Image createTargetImage(OsType os) {
        return Image.builder()
                .withUuid("target-image")
                .withOs(os.getOs())
                .withOsType(os.getOsType())
                .withRepo(Map.of(os.getOsType(), "https://archive.cloudera.com/p/cm-public/7.12.0.400-57266911/" + os.getOsType() + "/yum/"))
                .build();
    }

    private ClouderaManagerProduct createCmProduct(OsType osType, boolean cdh) {
        return new ClouderaManagerProduct()
                .withName(cdh ? "CDH" : PRE_WARM_PARCEL_NAME)
                .withParcel(cdh ? "https://archive.cloudera.com/p/cdp-public/7.2.17.1200/parcels/"
                        : "https://archive.cloudera.com/p/cfm2/2.2.7.1200/" + osType.getOsType() + "/yum/tars/parcel");
    }
}
