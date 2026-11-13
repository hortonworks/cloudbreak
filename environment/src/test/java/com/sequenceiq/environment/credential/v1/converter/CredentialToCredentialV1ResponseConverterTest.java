package com.sequenceiq.environment.credential.v1.converter;

import static org.junit.jupiter.api.Assertions.assertNotNull;

import jakarta.inject.Inject;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import com.sequenceiq.cloudbreak.service.secret.model.StringToSecretResponseConverter;
import com.sequenceiq.environment.credential.domain.Credential;
import com.sequenceiq.environment.credential.v1.converter.aws.AwsCredentialV1ParametersToAwsCredentialAttributesConverter;
import com.sequenceiq.environment.credential.v1.converter.azure.AzureCredentialAttributesToAzureCredentialResponseParametersConverter;
import com.sequenceiq.environment.credential.v1.converter.gcp.GcpCredentialV1ParametersToGcpCredentialAttributesConverter;
import com.sequenceiq.environment.credential.v1.converter.mock.MockCredentialV1ParametersToMockCredentialAttributesConverter;
import com.sequenceiq.environment.credential.v1.converter.openstack.OpenStackCredentialV1ParametersToOpenStackCredentialAttributesConverter;
import com.sequenceiq.environment.credential.v1.converter.yarn.YarnCredentialV1ParametersToAwsYarnAttributesConverter;
import com.sequenceiq.environment.credential.validation.CredentialValidator;
import com.sequenceiq.environment.credential.validation.definition.CredentialDefinitionService;

@ExtendWith(SpringExtension.class)
public class CredentialToCredentialV1ResponseConverterTest {

    private static final Credential CREDENTIAL = new Credential();

    private static final String CREDENTIAL_NAME = "testcredential";

    private static final String PLATFORM = "PLATFORM";

    @MockitoBean
    private CredentialValidator credentialValidator;

    @MockitoBean
    private CredentialDefinitionService credentialDefinitionService;

    @MockitoBean
    private AwsCredentialV1ParametersToAwsCredentialAttributesConverter awsConverter;

    @MockitoBean
    private AzureCredentialAttributesToAzureCredentialResponseParametersConverter azureConverter;

    @MockitoBean
    private GcpCredentialV1ParametersToGcpCredentialAttributesConverter gcpConverter;

    @MockitoBean
    private MockCredentialV1ParametersToMockCredentialAttributesConverter mockConverter;

    @MockitoBean
    private YarnCredentialV1ParametersToAwsYarnAttributesConverter yarnConverter;

    @MockitoBean
    private StringToSecretResponseConverter secretConverter;

    @MockitoBean
    private OpenStackCredentialV1ParametersToOpenStackCredentialAttributesConverter openStackConverter;

    @Inject
    private CredentialToCredentialV1ResponseConverter converterUnderTest;

    @BeforeEach
    public void setupTestCredential() {
        CREDENTIAL.setName(CREDENTIAL_NAME);
        CREDENTIAL.setCloudPlatform(PLATFORM);
    }

    @Test
    public void testCredentialToCredentialResponseConverterHasCreated() {
        assertNotNull(converterUnderTest.convert(CREDENTIAL).getCreated());
    }

    @Configuration
    @Import(CredentialToCredentialV1ResponseConverter.class)
    static class Config {
    }
}
