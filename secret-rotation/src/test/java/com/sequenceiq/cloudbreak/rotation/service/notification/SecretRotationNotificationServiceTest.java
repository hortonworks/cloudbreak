package com.sequenceiq.cloudbreak.rotation.service.notification;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.cloudbreak.message.CloudbreakMessagesService;
import com.sequenceiq.cloudbreak.rotation.common.TestSecretType;

@ExtendWith(MockitoExtension.class)
class SecretRotationNotificationServiceTest {

    @Mock
    private CloudbreakMessagesService cloudbreakMessagesService;

    @InjectMocks
    private SecretRotationNotificationService underTest;

    @Test
    void testGetMessageWhenMessageExists() {
        when(cloudbreakMessagesService.getMessageIfExists("TestSecretType.DISPLAY_NAME.TEST")).thenReturn(Optional.of("Test secret"));

        String result = underTest.getMessage(TestSecretType.TEST, SecretListField.DISPLAY_NAME);

        assertEquals("Test secret", result);
    }

    @Test
    void testGetMessageFallsBackToEnumValueWhenMessageIsMissing() {
        when(cloudbreakMessagesService.getMessageIfExists("TestSecretType.DESCRIPTION.TEST_3")).thenReturn(Optional.empty());

        String result = underTest.getMessage(TestSecretType.TEST_3, SecretListField.DESCRIPTION);

        assertEquals(TestSecretType.TEST_3.value(), result);
    }
}
