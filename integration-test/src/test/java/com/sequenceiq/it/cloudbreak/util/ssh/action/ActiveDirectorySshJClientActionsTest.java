package com.sequenceiq.it.cloudbreak.util.ssh.action;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

class ActiveDirectorySshJClientActionsTest {

    private static final String SECRET = "aB3?x+Yz.9_k-Q?w";

    private static final String SETUP_COMMANDS = "set \"AD_DOMAIN=ad.org\"\n"
            + "set \"TRUST_SECRET=" + SECRET + "\"\n"
            + "netdom trust freeipa.org /Domain:%AD_DOMAIN% /Add /PasswordT:%TRUST_SECRET% /oneside:trusted";

    @Test
    void testExtractTrustSecret() {
        assertEquals(SECRET, ActiveDirectorySshJClientActions.extractTrustSecret(SETUP_COMMANDS));
    }

    @Test
    void testExtractTrustSecretWhenAbsent() {
        assertNull(ActiveDirectorySshJClientActions.extractTrustSecret("set \"AD_DOMAIN=ad.org\"\nnetdom trust remove"));
    }

    @Test
    void testMaskSecretReplacesEveryOccurrence() {
        String output = "set \"TRUST_SECRET=" + SECRET + "\"\nnetdom trust /PasswordT:" + SECRET + " /verbose";

        assertEquals("set \"TRUST_SECRET=***\"\nnetdom trust /PasswordT:*** /verbose", ActiveDirectorySshJClientActions.maskSecret(output, SECRET));
    }

    @Test
    void testMaskSecretWithoutSecretLeavesTextUntouched() {
        assertEquals("output", ActiveDirectorySshJClientActions.maskSecret("output", null));
        assertEquals("output", ActiveDirectorySshJClientActions.maskSecret("output", " "));
        assertNull(ActiveDirectorySshJClientActions.maskSecret(null, SECRET));
    }
}
