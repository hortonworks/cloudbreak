package com.sequenceiq.redbeams.service.stack;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.security.cert.X509Certificate;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import com.sequenceiq.cloudbreak.cloud.TagKeyNormalizer;
import com.sequenceiq.cloudbreak.cloud.context.CloudContext;
import com.sequenceiq.cloudbreak.cloud.gcp.tag.CloudPlatformTagKeyNormalizerProvider;
import com.sequenceiq.cloudbreak.cloud.model.CloudCredential;
import com.sequenceiq.cloudbreak.cloud.model.DatabaseStack;
import com.sequenceiq.cloudbreak.common.exception.NotFoundException;
import com.sequenceiq.cloudbreak.common.json.Json;
import com.sequenceiq.redbeams.api.endpoint.v4.databaseserver.responses.SslCertificateType;
import com.sequenceiq.redbeams.configuration.DatabaseServerSslCertificateConfig;
import com.sequenceiq.redbeams.configuration.SslCertificateEntry;
import com.sequenceiq.redbeams.domain.stack.DBStack;
import com.sequenceiq.redbeams.domain.stack.DatabaseServer;
import com.sequenceiq.redbeams.domain.stack.SslConfig;
import com.sequenceiq.redbeams.service.sslcertificate.DatabaseServerSslCertificateSyncService;
import com.sequenceiq.redbeams.service.sslcertificate.SslConfigService;

@ExtendWith(MockitoExtension.class)
public class DBStackUpdaterTest {

    private static final Long STACK_ID = 1L;

    private static final X509Certificate X_509_CERT = mock(X509Certificate.class);

    @InjectMocks
    private DBStackUpdater underTest;

    @Mock
    private DatabaseServerSslCertificateConfig databaseServerSslCertificateConfig;

    @Mock
    private DBStackService dbStackService;

    @Mock
    private DBStack dbStack;

    @Mock
    private CloudContext cloudContext;

    @Mock
    private CloudCredential cloudCredential;

    @Mock
    private DatabaseStack databaseStack;

    @Mock
    private DatabaseServerSslCertificateSyncService databaseServerSslCertificateSyncService;

    @Mock
    private SslConfigService sslConfigService;

    @Mock
    private CloudPlatformTagKeyNormalizerProvider tagKeyNormalizerProvider;

    @Captor
    private ArgumentCaptor<SslConfig> sslConfigArgumentCaptor;

    @Test
    public void testUpdateSslConfigWhenDBStackExistsEnabledAndActiveCertFound() throws Exception {
        SslConfig sslConfig = new SslConfig();
        sslConfig.setSslCertificateType(SslCertificateType.CLOUD_PROVIDER_OWNED);
        Set<SslCertificateEntry> certificateEntries = new LinkedHashSet<>();
        certificateEntries.add(new SslCertificateEntry(0,
                "cloudkey",
                "cloudPlatform",
                "cloudPlatform",
                "certPem0",
                X_509_CERT));
        certificateEntries.add(new SslCertificateEntry(1,
                "cloudkey",
                "cloudPlatform",
                "cloudPlatform",
                "certPem1",
                X_509_CERT));
        Set<String> certPems = new LinkedHashSet<>();
        certPems.add("certPem0");
        certPems.add("certPem1");
        when(dbStackService.findById(STACK_ID)).thenReturn(Optional.of(dbStack));
        when(dbStack.getSslConfig()).thenReturn(1L);
        when(sslConfigService.fetchById(1L)).thenReturn(Optional.of(sslConfig));
        when(dbStack.getCloudPlatform()).thenReturn("cloudPlatform");
        when(dbStack.getRegion()).thenReturn("region");
        when(databaseServerSslCertificateConfig.isCloudPlatformAndRegionSupportedForCerts(any(), any())).thenReturn(true);
        when(databaseServerSslCertificateConfig.getCertsByCloudPlatformAndRegion("cloudPlatform", "region")).thenReturn(certificateEntries);
        when(databaseServerSslCertificateConfig.getMaxVersionByCloudPlatformAndRegion("cloudPlatform", "region")).thenReturn(1);

        underTest.updateSslConfig(STACK_ID, cloudContext, cloudCredential, databaseStack);
        assertEquals(1, sslConfig.getSslCertificateActiveVersion());
        assertEquals(certPems, sslConfig.getSslCertificates());
        assertEquals("cloudPlatform", sslConfig.getSslCertificateActiveCloudProviderIdentifier());
        assertEquals(SslCertificateType.CLOUD_PROVIDER_OWNED, sslConfig.getSslCertificateType());

        verify(sslConfigService).save(sslConfigArgumentCaptor.capture());
        verify(databaseServerSslCertificateSyncService).syncSslCertificateIfNeeded(any(), any(), any(), any());
        assertThat(sslConfigArgumentCaptor.getValue().getSslCertificateExpirationDate())
                .isEqualTo(certificateEntries.stream()
                        .filter(e -> e.version() == sslConfigArgumentCaptor.getValue().getSslCertificateActiveVersion())
                        .findFirst()
                        .get()
                        .expirationDate());
    }

    @Test
    public void testUpdateSslConfigWhenDBStackSyncDropRuntimeException() throws Exception {
        SslConfig sslConfig = new SslConfig();
        sslConfig.setSslCertificateType(SslCertificateType.CLOUD_PROVIDER_OWNED);
        Set<SslCertificateEntry> certificateEntries = new LinkedHashSet<>();
        certificateEntries.add(new SslCertificateEntry(0,
                "cloudkey",
                "cloudPlatform",
                "cloudPlatform",
                "certPem0",
                X_509_CERT));
        certificateEntries.add(new SslCertificateEntry(1,
                "cloudkey",
                "cloudPlatform",
                "cloudPlatform",
                "certPem1",
                X_509_CERT));
        Set<String> certPems = new LinkedHashSet<>();
        certPems.add("certPem0");
        certPems.add("certPem1");
        when(dbStackService.findById(STACK_ID)).thenReturn(Optional.of(dbStack));
        when(dbStack.getSslConfig()).thenReturn(1L);
        when(sslConfigService.fetchById(1L)).thenReturn(Optional.of(sslConfig));
        when(dbStack.getCloudPlatform()).thenReturn("cloudPlatform");
        when(dbStack.getRegion()).thenReturn("region");
        when(databaseServerSslCertificateConfig.isCloudPlatformAndRegionSupportedForCerts(any(), any())).thenReturn(true);
        when(databaseServerSslCertificateConfig.getCertsByCloudPlatformAndRegion("cloudPlatform", "region")).thenReturn(certificateEntries);
        when(databaseServerSslCertificateConfig.getMaxVersionByCloudPlatformAndRegion("cloudPlatform", "region")).thenReturn(1);
        doThrow(new RuntimeException("test")).when(databaseServerSslCertificateSyncService)
                .syncSslCertificateIfNeeded(any(), any(), any(), any());

        RuntimeException actualException = assertThrows(RuntimeException.class, () ->
                underTest.updateSslConfig(STACK_ID, cloudContext, cloudCredential, databaseStack));

        assertEquals(1, sslConfig.getSslCertificateActiveVersion());
        assertNotNull(actualException);
        assertEquals(certPems, sslConfig.getSslCertificates());
        assertEquals("cloudPlatform", sslConfig.getSslCertificateActiveCloudProviderIdentifier());
        assertEquals(SslCertificateType.CLOUD_PROVIDER_OWNED, sslConfig.getSslCertificateType());

        verify(databaseServerSslCertificateSyncService).syncSslCertificateIfNeeded(any(), any(), any(), any());
    }

    @Test
    public void testUpdateSslConfigWhenDBStackExistsAndActiveCertNotFound() {
        SslConfig sslConfig = new SslConfig();
        sslConfig.setSslCertificateType(SslCertificateType.CLOUD_PROVIDER_OWNED);
        Set<SslCertificateEntry> certificateEntries = new LinkedHashSet<>();
        certificateEntries.add(new SslCertificateEntry(0,
                "cloudkey",
                "cloudPlatform",
                "cloudPlatform",
                "certPem0",
                X_509_CERT));
        when(dbStackService.findById(STACK_ID)).thenReturn(Optional.of(dbStack));
        when(dbStack.getSslConfig()).thenReturn(1L);
        when(sslConfigService.fetchById(1L)).thenReturn(Optional.of(sslConfig));
        when(dbStack.getCloudPlatform()).thenReturn("cloudPlatform");
        when(dbStack.getRegion()).thenReturn("region");
        when(dbStack.getName()).thenReturn("name");
        when(databaseServerSslCertificateConfig.isCloudPlatformAndRegionSupportedForCerts(any(), any())).thenReturn(true);
        when(databaseServerSslCertificateConfig.getCertsByCloudPlatformAndRegion("cloudPlatform", "region")).thenReturn(certificateEntries);
        when(databaseServerSslCertificateConfig.getMaxVersionByCloudPlatformAndRegion("cloudPlatform", "region")).thenReturn(1);

        NotFoundException actual = assertThrows(NotFoundException.class, () ->
                underTest.updateSslConfig(STACK_ID, cloudContext, cloudCredential, databaseStack));
        assertEquals("Active SSL cert cannot be found for name", actual.getMessage());

        verify(sslConfigService, never()).save(any(SslConfig.class));
    }

    @Test
    public void testUpdateSslConfigWhenDBStackExistsButCloudProviderNotSupported() {
        SslConfig sslConfig = new SslConfig();
        sslConfig.setSslCertificateType(SslCertificateType.CLOUD_PROVIDER_OWNED);
        when(dbStackService.findById(STACK_ID)).thenReturn(Optional.of(dbStack));
        when(dbStack.getSslConfig()).thenReturn(1L);
        when(sslConfigService.fetchById(1L)).thenReturn(Optional.of(sslConfig));
        when(dbStack.getCloudPlatform()).thenReturn("cloudPlatform");
        when(dbStack.getRegion()).thenReturn("region");
        when(databaseServerSslCertificateConfig.isCloudPlatformAndRegionSupportedForCerts(any(), any())).thenReturn(false);

        underTest.updateSslConfig(STACK_ID, cloudContext, cloudCredential, databaseStack);

        verify(sslConfigService, times(0)).save(any(SslConfig.class));
    }

    @Test
    public void testUpdateSslConfigWhenDBStackNotExists() {
        when(dbStackService.findById(STACK_ID)).thenReturn(Optional.empty());
        underTest.updateSslConfig(STACK_ID, cloudContext, cloudCredential, databaseStack);
        verifyNoInteractions(sslConfigService);
    }

    @Test
    public void testUpdateSslConfigWhenSslConfigIsNull() {
        when(dbStackService.findById(STACK_ID)).thenReturn(Optional.of(dbStack));
        when(dbStack.getSslConfig()).thenReturn(null);
        when(sslConfigService.fetchById(any())).thenReturn(Optional.empty());
        underTest.updateSslConfig(STACK_ID, cloudContext, cloudCredential, databaseStack);
        verify(sslConfigService, never()).save(any(SslConfig.class));
    }

    @Test
    public void testUpdateSslConfigWhenSslDisabled() {
        SslConfig sslConfig = new SslConfig();
        sslConfig.setSslCertificateType(SslCertificateType.NONE);
        when(dbStackService.findById(STACK_ID)).thenReturn(Optional.of(dbStack));
        when(dbStack.getSslConfig()).thenReturn(1L);
        when(sslConfigService.fetchById(1L)).thenReturn(Optional.of(sslConfig));
        underTest.updateSslConfig(STACK_ID, cloudContext, cloudCredential, databaseStack);
        verify(sslConfigService, never()).save(any(SslConfig.class));
    }

    @Test
    void testModifyUserDefinedTags() {
        DBStack stack = stack();
        when(dbStackService.getById(STACK_ID)).thenReturn(stack);
        when(tagKeyNormalizerProvider.forPlatform("AWS")).thenReturn(TagKeyNormalizer.IDENTITY);

        underTest.modifyUserDefinedTags(STACK_ID, Map.of("owner", "jane doe", "custom", "custom"), Set.of("toRemove"));

        assertEquals(stackTags(Map.of("owner", "jane doe", "custom", "custom")), stack.getTags());
        verify(dbStackService, times(1)).save(stack);
    }

    @Test
    void testModifyUserDefinedTagsRemovesTagsWithNormalizerOfStackPlatform() {
        DBStack stack = stack();
        stack.setCloudPlatform("AZURE");
        stack.setTags(stackTags(Map.of("Custom", "value", "other", "value")));
        when(dbStackService.getById(STACK_ID)).thenReturn(stack);
        when(tagKeyNormalizerProvider.forPlatform("AZURE")).thenReturn(key -> key.toLowerCase(Locale.ROOT));

        underTest.modifyUserDefinedTags(STACK_ID, Map.of(), Set.of("custom"));

        assertEquals(stackTags(Map.of("other", "value")), stack.getTags());
        verify(dbStackService).save(stack);
    }

    @Test
    void testModifyUserDefinedTagsRetriesWithRefetchedStackOnConcurrentUpdate() {
        DBStack staleStack = stack();
        DBStack freshStack = stack();
        when(dbStackService.getById(STACK_ID)).thenReturn(staleStack, freshStack);
        when(dbStackService.save(staleStack)).thenThrow(new ObjectOptimisticLockingFailureException(DBStack.class, STACK_ID));
        when(tagKeyNormalizerProvider.forPlatform("AWS")).thenReturn(TagKeyNormalizer.IDENTITY);

        underTest.modifyUserDefinedTags(STACK_ID, Map.of("custom", "custom"), Set.of("toRemove"));

        assertEquals(stackTags(Map.of("owner", "john doe", "custom", "custom")), freshStack.getTags());
        verify(dbStackService).save(freshStack);
    }

    @Test
    void testModifyUserDefinedTagsFailsWhenRetryAlsoConflicts() {
        when(dbStackService.getById(STACK_ID)).thenReturn(stack(), stack());
        when(tagKeyNormalizerProvider.forPlatform("AWS")).thenReturn(TagKeyNormalizer.IDENTITY);
        when(dbStackService.save(any(DBStack.class))).thenThrow(new ObjectOptimisticLockingFailureException(DBStack.class, STACK_ID));

        assertThrows(ObjectOptimisticLockingFailureException.class,
                () -> underTest.modifyUserDefinedTags(STACK_ID, Map.of("custom", "custom"), Set.of()));

        verify(dbStackService, times(2)).save(any(DBStack.class));
    }

    @Test
    void testModifyUserDefinedTagsDoesNothingWithoutChanges() {
        underTest.modifyUserDefinedTags(STACK_ID, Map.of(), Set.of());

        verifyNoInteractions(dbStackService);
    }

    private DBStack stack() {
        DBStack stack = new DBStack();
        stack.setResourceCrn("resourceCrn");
        stack.setCloudPlatform("AWS");
        stack.setTags(stackTags(Map.of("owner", "john doe", "toRemove", "value")));
        return stack;
    }

    private Json stackTags(Map<String, String> userDefinedTags) {
        return new Json(Map.of("userDefinedTags", new HashMap<>(userDefinedTags),
                "applicationTags", new HashMap<>(Map.of("application", "app")),
                "defaultTags", new HashMap<>(Map.of("owner", "john doe", "creation-timestamp", "1773042126"))));
    }

    @Test
    void testUpdateInstanceTypeAndStorageSize() {
        DBStack stack = createStackWithDatabaseServer();
        when(dbStackService.getById(STACK_ID)).thenReturn(stack);

        underTest.updateInstanceTypeAndStorageSize(STACK_ID, "db.m5.xlarge", 200L);

        assertEquals("db.m5.xlarge", stack.getDatabaseServer().getInstanceType());
        assertEquals(200L, stack.getDatabaseServer().getStorageSize());
        verify(dbStackService).save(stack);
    }

    @Test
    void testUpdateInstanceTypeKeepsTheStorageSizeWhenItIsNotReported() {
        DBStack stack = createStackWithDatabaseServer();
        when(dbStackService.getById(STACK_ID)).thenReturn(stack);

        underTest.updateInstanceTypeAndStorageSize(STACK_ID, "db.m5.xlarge", null);

        assertEquals("db.m5.xlarge", stack.getDatabaseServer().getInstanceType());
        assertEquals(100L, stack.getDatabaseServer().getStorageSize());
        verify(dbStackService).save(stack);
    }

    private static DBStack createStackWithDatabaseServer() {
        DatabaseServer databaseServer = new DatabaseServer();
        databaseServer.setInstanceType("db.m5.large");
        databaseServer.setStorageSize(100L);
        DBStack stack = new DBStack();
        stack.setDatabaseServer(databaseServer);
        return stack;
    }
}
