package com.sequenceiq.cloudbreak.cloud.azure.rest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.net.URI;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

import com.sequenceiq.cloudbreak.cloud.azure.image.marketplace.AzureImageTerms;

class AzureRestTemplateFactoryTest {

    private final AzureRestTemplateFactory underTest = new AzureRestTemplateFactory();

    @Test
    void createShouldNotRegisterTheJackson3Converter() {
        assertThat(underTest.create().getMessageConverters())
                .noneMatch(JacksonJsonHttpMessageConverter.class::isInstance);
    }

    /**
     * Framework 7 would hand this template the Jackson 3 converter, whose FAIL_ON_NULL_FOR_PRIMITIVES
     * default is true, so an explicit null for the primitive accepted would throw instead of
     * deserializing as false the way the pinned Jackson 2 does. See CB-35266.
     */
    @Test
    void shouldDeserializeExplicitNullForAPrimitiveAsFalse() {
        RestTemplate restTemplate = underTest.create();
        MockRestServiceServer server = MockRestServiceServer.bindTo(restTemplate).build();
        server.expect(requestTo("https://example.invalid/terms"))
                .andRespond(withSuccess("{\"id\":\"i\",\"properties\":{\"accepted\":null,\"product\":\"p\"}}",
                        MediaType.APPLICATION_JSON));

        AzureImageTerms terms = restTemplate.getForObject(URI.create("https://example.invalid/terms"), AzureImageTerms.class);

        assertThat(terms).isNotNull();
        assertThat(terms.getProperties().isAccepted()).isFalse();
        assertThat(terms.getProperties().getProduct()).isEqualTo("p");
        server.verify();
    }
}
