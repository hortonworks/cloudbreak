package com.sequenceiq.cloudbreak.service.parcel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import jakarta.ws.rs.ProcessingException;
import jakarta.ws.rs.client.Client;
import jakarta.ws.rs.client.Invocation;
import jakarta.ws.rs.client.WebTarget;
import jakarta.ws.rs.core.Response;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.stubbing.OngoingStubbing;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import com.sequenceiq.cloudbreak.auth.PaywallCredentialPopulator;
import com.sequenceiq.cloudbreak.client.RestClientFactory;
import com.sequenceiq.cloudbreak.cluster.service.ClusterComponentConfigProvider;
import com.sequenceiq.cloudbreak.service.cluster.ClusterApiConnectors;
import com.sequenceiq.cloudbreak.service.stack.CentralCDHVersionCoordinator;
import com.sequenceiq.cloudbreak.service.upgrade.ClusterComponentUpdater;
import com.sequenceiq.cloudbreak.service.upgrade.sync.component.ImageReaderService;

@SpringBootTest
@ExtendWith(SpringExtension.class)
// ParcelAvailabilityRetrievalService is registered so @MockitoSpyBean has a real bean to wrap;
// @SpyBean used to create one when absent, @MockitoSpyBean does not.
@ContextConfiguration(classes = {ParcelService.class, ParcelAvailabilityRetrievalService.class})
@TestPropertySource(properties = {"cb.parcel.retry.backOffDelay=5"})
public class ParcelServiceIntTest {

    private static final String ARCHIVE_PARCEL = "https://archive.cloudera.com/parcel";

    private static final String NON_ARCHIVE_PARCEL = "https://example.com/parcel";

    private static final String ERROR_MESSAGE = "Failed to fetch the head";

    @Autowired
    private ParcelAvailabilityRetrievalService underTest;

    @MockitoBean
    private ClusterComponentConfigProvider clusterComponentConfigProvider;

    @MockitoBean
    private ClouderaManagerProductTransformer clouderaManagerProductTransformer;

    @MockitoBean
    private ParcelFilterService parcelFilterService;

    @MockitoBean
    private ClusterApiConnectors clusterApiConnectors;

    @MockitoBean
    private ClusterComponentUpdater clusterComponentUpdater;

    @MockitoBean
    private CentralCDHVersionCoordinator centralCDHVersionCoordinator;

    @MockitoBean
    private ImageReaderService imageReaderService;

    @MockitoBean
    private RestClientFactory restClientFactory;

    @MockitoBean
    private PaywallCredentialPopulator paywallCredentialPopulator;

    @MockitoSpyBean
    private ParcelAvailabilityRetrievalService parcelAvailabilityRetrievalService;

    @MockitoBean
    private Client client;

    @BeforeEach
    void setUp() {
        when(restClientFactory.getOrCreateWithFollowRedirects()).thenReturn(client);
    }

    @Test
    void testGetHeadResponseForParcelShouldReturnResponseWithoutRetry() {
        setUpMocks(ARCHIVE_PARCEL, 0, null, List.of(200));
        Response actual = underTest.getHeadResponseForParcel(ARCHIVE_PARCEL);
        assertEquals(200, actual.getStatus());
        verify(restClientFactory, times(1)).getOrCreateWithFollowRedirects();
    }

    @Test
    void testGetHeadResponseForParcelShouldRetryOnProcessingException() {
        setUpMocks(ARCHIVE_PARCEL, 2, new ProcessingException(ERROR_MESSAGE), List.of(200));
        Response actual = underTest.getHeadResponseForParcel(ARCHIVE_PARCEL);
        assertEquals(200, actual.getStatus());
        verify(restClientFactory, times(3)).getOrCreateWithFollowRedirects();
    }

    @Test
    void testGetHeadResponseForParcelShouldThrowExceptionAfterRetriesExhausted() {
        setUpMocks(ARCHIVE_PARCEL, 3, new ProcessingException(ERROR_MESSAGE), List.of());
        assertThrows(ProcessingException.class, () -> underTest.getHeadResponseForParcel(ARCHIVE_PARCEL));
        verify(restClientFactory, times(3)).getOrCreateWithFollowRedirects();
    }

    @Test
    void testGetHeadResponseForParcelShouldNotRetryForNonArchiveUrl() {
        setUpMocks(NON_ARCHIVE_PARCEL, 1, new ProcessingException(ERROR_MESSAGE), List.of());
        assertThrows(ProcessingException.class, () -> underTest.getHeadResponseForParcel(NON_ARCHIVE_PARCEL));
        verify(restClientFactory, times(1)).getOrCreateWithFollowRedirects();
    }

    private void setUpMocks(String url, int exceptionCount, Exception e, List<Integer> statuses) {
        WebTarget webTarget = mock(WebTarget.class);
        Invocation.Builder request = mock(Invocation.Builder.class);
        when(client.target(url)).thenReturn(webTarget);
        when(webTarget.request()).thenReturn(request);
        OngoingStubbing<Response> ongoingStubbing = null;
        while (exceptionCount-- > 0) {
            ongoingStubbing = (ongoingStubbing == null) ? when(request.head()).thenThrow(e) : ongoingStubbing.thenThrow(e);
        }
        for (int status : statuses) {
            Response response = Response.status(status).build();
            ongoingStubbing = (ongoingStubbing == null) ? when(request.head()).thenReturn(response) : ongoingStubbing.thenReturn(response);
        }
    }
}
