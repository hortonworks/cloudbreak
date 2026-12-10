package com.sequenceiq.environment.environment.flow.modify.proxy.event;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class EnvProxyModificationDefaultEventTest {

    private static final String SOURCE_SELECTOR = "source-selector";

    private static final String TARGET_SELECTOR = "target-selector";

    private static final long ENV_ID = 1L;

    private static final String ENV_CRN = "env-crn";

    private static final String ENV_NAME = "env-name";

    private static final String PROXY_CRN = "proxy-crn";

    private static final String PREV_PROXY_CRN = "prev-proxy-crn";

    @Test
    void fromCopiesAllFieldsAndUsesGivenSelector() {
        EnvProxyModificationDefaultEvent source = EnvProxyModificationDefaultEvent.builder()
                .withSelector(SOURCE_SELECTOR)
                .withResourceId(ENV_ID)
                .withResourceCrn(ENV_CRN)
                .withResourceName(ENV_NAME)
                .withProxyConfigCrn(PROXY_CRN)
                .withPreviousProxyConfigCrn(PREV_PROXY_CRN)
                .build();

        EnvProxyModificationDefaultEvent result = EnvProxyModificationDefaultEvent.from(source, TARGET_SELECTOR);

        assertThat(result.selector()).isEqualTo(TARGET_SELECTOR);
        assertThat(result.getResourceId()).isEqualTo(ENV_ID);
        assertThat(result.getResourceCrn()).isEqualTo(ENV_CRN);
        assertThat(result.getResourceName()).isEqualTo(ENV_NAME);
        assertThat(result.getProxyConfigCrn()).isEqualTo(PROXY_CRN);
        assertThat(result.getPreviousProxyConfigCrn()).isEqualTo(PREV_PROXY_CRN);
    }

    @Test
    void fromKeepsNullProxyConfigCrn() {
        EnvProxyModificationDefaultEvent source = EnvProxyModificationDefaultEvent.builder()
                .withSelector(SOURCE_SELECTOR)
                .withResourceId(ENV_ID)
                .withResourceCrn(ENV_CRN)
                .withResourceName(ENV_NAME)
                .withProxyConfigCrn(null)
                .withPreviousProxyConfigCrn(PREV_PROXY_CRN)
                .build();

        EnvProxyModificationDefaultEvent result = EnvProxyModificationDefaultEvent.from(source, TARGET_SELECTOR);

        assertThat(result.getProxyConfigCrn()).isNull();
        assertThat(result.getPreviousProxyConfigCrn()).isEqualTo(PREV_PROXY_CRN);
    }
}
