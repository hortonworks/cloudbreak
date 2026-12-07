package com.sequenceiq.cloudbreak.service.upgrade.image.filter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.cloudbreak.cloud.model.catalog.Image;
import com.sequenceiq.cloudbreak.domain.stack.Database;
import com.sequenceiq.cloudbreak.service.stack.StackDtoService;
import com.sequenceiq.cloudbreak.service.upgrade.image.ImageFilterParams;
import com.sequenceiq.cloudbreak.service.upgrade.image.ImageFilterResult;
import com.sequenceiq.cloudbreak.service.upgrade.validation.EmbeddedDatabaseVersionService;
import com.sequenceiq.cloudbreak.view.ClusterView;

@ExtendWith(MockitoExtension.class)
class EmbeddedDatabaseVersionImageFilterTest {

    private static final String CURRENT_IMAGE_ID = "current-image";

    private static final String TARGET_IMAGE_ID = "target-image";

    private static final String ENGINE_VERSION = "14";

    private static final Long STACK_ID = 1L;

    @Mock
    private EmbeddedDatabaseVersionService embeddedDatabaseVersionService;

    @Mock
    private StackDtoService stackDtoService;

    @Mock
    private ClusterView clusterView;

    @InjectMocks
    private EmbeddedDatabaseVersionImageFilter underTest;

    @Test
    void testFilterRemovesImagesWhichTheServiceDoesNotPermit() {
        Database database = embeddedDatabase();
        com.sequenceiq.cloudbreak.cloud.model.Image currentImage = currentImage();
        Image older = image("older", "7.3.2");
        Image newer = image("newer", "7.3.2");
        when(embeddedDatabaseVersionService.isUpgradePermitted(currentImage, older, ENGINE_VERSION, "7.3.2")).thenReturn(false);
        when(embeddedDatabaseVersionService.isUpgradePermitted(currentImage, newer, ENGINE_VERSION, "7.3.2")).thenReturn(true);

        ImageFilterResult result = underTest.filter(new ImageFilterResult(List.of(older, newer)), params(database, currentImage, null));

        assertThat(result.getImages()).containsExactly(newer);
        assertEquals(ImageFilterResult.EMPTY_REASON, result.getReason());
    }

    @Test
    void testFilterPassesTheRuntimeVersionOfEveryCandidateImageToTheService() {
        Database database = embeddedDatabase();
        com.sequenceiq.cloudbreak.cloud.model.Image currentImage = currentImage();
        Image runtime731 = image("runtime-731", "7.3.1");
        Image runtime732 = image("runtime-732", "7.3.2");
        when(embeddedDatabaseVersionService.isUpgradePermitted(any(), any(), any(), any())).thenReturn(true);

        underTest.filter(new ImageFilterResult(List.of(runtime731, runtime732)), params(database, currentImage, null));

        verify(embeddedDatabaseVersionService).isUpgradePermitted(currentImage, runtime731, ENGINE_VERSION, "7.3.1");
        verify(embeddedDatabaseVersionService).isUpgradePermitted(currentImage, runtime732, ENGINE_VERSION, "7.3.2");
    }

    @Test
    void testFilterReturnsInputUnchangedWhenDatabaseIsExternal() {
        when(clusterView.hasExternalDatabase()).thenReturn(true);
        when(stackDtoService.getClusterViewByStackId(STACK_ID)).thenReturn(clusterView);
        ImageFilterResult input = new ImageFilterResult(List.of(image("image", "7.3.2")));

        ImageFilterResult result = underTest.filter(input, ImageFilterParams.builder()
                .withCurrentImage(currentImage())
                .withStackId(STACK_ID)
                .build());

        assertThat(result).isSameAs(input);
        verify(stackDtoService, never()).getDatabaseByStackId(any());
        verify(embeddedDatabaseVersionService, never()).isUpgradePermitted(any(), any(), any(), any());
    }

    @Test
    void testFilterReturnsInputUnchangedWhenClusterIsMissing() {
        when(stackDtoService.getClusterViewByStackId(STACK_ID)).thenReturn(null);
        ImageFilterResult input = new ImageFilterResult(List.of(image("image", "7.3.2")));

        ImageFilterResult result = underTest.filter(input, ImageFilterParams.builder()
                .withCurrentImage(currentImage())
                .withStackId(STACK_ID)
                .build());

        assertThat(result).isSameAs(input);
        verify(stackDtoService, never()).getDatabaseByStackId(any());
        verify(embeddedDatabaseVersionService, never()).isUpgradePermitted(any(), any(), any(), any());
    }

    @Test
    void testFilterReturnsInputUnchangedWhenDatabaseIsMissing() {
        when(clusterView.hasExternalDatabase()).thenReturn(false);
        when(stackDtoService.getClusterViewByStackId(STACK_ID)).thenReturn(clusterView);
        when(stackDtoService.getDatabaseByStackId(STACK_ID)).thenReturn(Optional.empty());
        ImageFilterResult input = new ImageFilterResult(List.of(image("image", "7.3.2")));

        ImageFilterResult result = underTest.filter(input, ImageFilterParams.builder()
                .withCurrentImage(currentImage())
                .withStackId(STACK_ID)
                .build());

        assertThat(result).isSameAs(input);
        verify(embeddedDatabaseVersionService, never()).isUpgradePermitted(any(), any(), any(), any());
    }

    @Test
    void testFilterWhenAllImagesAreNotPermittedThenReasonIsReturned() {
        Database database = embeddedDatabase();
        when(embeddedDatabaseVersionService.isUpgradePermitted(any(), any(), any(), any())).thenReturn(false);

        ImageFilterResult result = underTest.filter(new ImageFilterResult(List.of(image("older-1", "7.3.2"), image("older-2", "7.3.2"))),
                params(database, currentImage(), null));

        assertThat(result.getImages()).isEmpty();
        assertEquals("There are no eligible images to upgrade because every candidate image contains older PostgreSQL packages than the current one.",
                result.getReason());
    }

    @Test
    void testFilterWhenTargetImageIsNotPermittedThenCantUpgradeToImageReasonIsReturned() {
        Database database = embeddedDatabase();
        when(embeddedDatabaseVersionService.isUpgradePermitted(any(), any(), any(), any())).thenReturn(false);

        ImageFilterResult result = underTest.filter(new ImageFilterResult(List.of(image(TARGET_IMAGE_ID, "7.3.2"))),
                params(database, currentImage(), TARGET_IMAGE_ID));

        assertThat(result.getImages()).isEmpty();
        assertEquals("Can't upgrade to 'target-image' image from 'current-image' image. "
                + "The selected image contains older PostgreSQL packages than the current one.", result.getReason());
    }

    @Test
    void testFilterWhenTargetImageIsPermittedThenImageIsKept() {
        Database database = embeddedDatabase();
        Image target = image(TARGET_IMAGE_ID, "7.3.2");
        when(embeddedDatabaseVersionService.isUpgradePermitted(any(), any(), any(), any())).thenReturn(true);

        ImageFilterResult result = underTest.filter(new ImageFilterResult(List.of(target)), params(database, currentImage(), TARGET_IMAGE_ID));

        assertThat(result.getImages()).containsExactly(target);
        assertEquals(ImageFilterResult.EMPTY_REASON, result.getReason());
    }

    @Test
    void testGetMessageWithoutTargetImage() {
        ImageFilterParams params = ImageFilterParams.builder()
                .withCurrentImage(currentImage())
                .build();

        assertEquals("There are no eligible images to upgrade because every candidate image contains older PostgreSQL packages than the current one.",
                underTest.getMessage(params));
    }

    @Test
    void testGetFilterOrderNumber() {
        assertEquals(11, underTest.getFilterOrderNumber());
    }

    private Database embeddedDatabase() {
        Database database = new Database();
        database.setExternalDatabaseEngineVersion(ENGINE_VERSION);
        return database;
    }

    private Image image(String uuid, String runtimeVersion) {
        return Image.builder()
                .withUuid(uuid)
                .withPackageVersions(Map.of("stack", runtimeVersion))
                .build();
    }

    private ImageFilterParams params(Database database, com.sequenceiq.cloudbreak.cloud.model.Image currentImage, String targetImageId) {
        when(clusterView.hasExternalDatabase()).thenReturn(false);
        when(stackDtoService.getClusterViewByStackId(STACK_ID)).thenReturn(clusterView);
        when(stackDtoService.getDatabaseByStackId(STACK_ID)).thenReturn(Optional.of(database));
        return ImageFilterParams.builder()
                .withCurrentImage(currentImage)
                .withStackId(STACK_ID)
                .withTargetImageId(targetImageId)
                .build();
    }

    private com.sequenceiq.cloudbreak.cloud.model.Image currentImage() {
        return com.sequenceiq.cloudbreak.cloud.model.Image.builder()
                .withImageId(CURRENT_IMAGE_ID)
                .build();
    }
}
