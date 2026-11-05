package com.sequenceiq.it.cloudbreak.util.aws;

import jakarta.inject.Inject;

import org.springframework.stereotype.Component;

import com.sequenceiq.it.cloudbreak.cloud.v4.aws.AwsProperties;

import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.awscore.client.builder.AwsClientBuilder;
import software.amazon.awssdk.regions.Region;

/**
 * Builds any AWS SDK client with the credential and region of the test, e.g. {@code awsClientFactory.build(RdsClient.builder())}.
 */
@Component
public class AwsClientFactory {

    @Inject
    private AwsProperties awsProperties;

    public <B extends AwsClientBuilder<B, C>, C> C build(B builder) {
        AwsBasicCredentials awsCredentials = AwsBasicCredentials.create(
                awsProperties.getCredential().getAccessKeyId(),
                awsProperties.getCredential().getSecretKey());
        return builder
                .credentialsProvider(StaticCredentialsProvider.create(awsCredentials))
                .region(Region.of(awsProperties.getRegion()))
                .build();
    }
}
