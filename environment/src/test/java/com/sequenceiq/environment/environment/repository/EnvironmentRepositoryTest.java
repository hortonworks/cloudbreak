package com.sequenceiq.environment.environment.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import com.sequenceiq.cloudbreak.common.json.Json;
import com.sequenceiq.environment.credential.domain.Credential;
import com.sequenceiq.environment.environment.domain.DefaultComputeCluster;
import com.sequenceiq.environment.environment.domain.Environment;

@ExtendWith(SpringExtension.class)
@DataJpaTest
@EntityScan(basePackages = {"com.sequenceiq.flow.domain",
        "com.sequenceiq.cloudbreak.rotation",
        "com.sequenceiq.environment",
        "com.sequenceiq.notification",
        "com.sequenceiq.cloudbreak.ha.domain",
        "com.sequenceiq.notification.domain",
        "com.sequenceiq.stackpatcher.domain",
        "com.sequenceiq.cloudbreak.structuredevent.domain"})
class EnvironmentRepositoryTest {

    private static final Json NEW_TAGS = new Json(Map.of("tagKey", "tagValue"));

    @Inject
    private EnvironmentRepository underTest;

    @Inject
    private TestEntityManager entityManager;

    @Test
    void updateTagsShouldIncrementVersion() {
        Environment environment = persistedEnvironment();
        Long originalVersion = environment.getVersion();
        entityManager.clear();

        int updatedRows = underTest.updateTags(environment.getId(), NEW_TAGS);

        assertThat(updatedRows).isEqualTo(1);
        entityManager.clear();
        Environment reloaded = underTest.findById(environment.getId()).orElseThrow();
        assertThat(reloaded.getTags().getValue()).contains("tagValue");
        assertThat(reloaded.getVersion()).isEqualTo(originalVersion + 1);
    }

    @Test
    void updateTagsShouldMakeConcurrentStaleEnvironmentSaveFail() {
        Environment environment = persistedEnvironment();
        entityManager.clear();
        Environment staleWriter = underTest.findById(environment.getId()).orElseThrow();
        entityManager.detach(staleWriter);

        underTest.updateTags(environment.getId(), NEW_TAGS);
        entityManager.clear();

        staleWriter.setDescription("set by a writer that loaded the environment before the tags were updated");
        assertThatThrownBy(() -> {
            underTest.save(staleWriter);
            entityManager.flush();
        }).isInstanceOf(ObjectOptimisticLockingFailureException.class);
    }

    private Environment persistedEnvironment() {
        Environment environment = entityManager.persistAndFlush(environment(entityManager.persistAndFlush(credential())));
        entityManager.flush();
        return environment;
    }

    private Credential credential() {
        Credential credential = new Credential();
        credential.setName("credential");
        credential.setCloudPlatform("AWS");
        credential.setAccountId("accountId");
        credential.setCreator("creator");
        credential.setResourceCrn("credentialCrn");
        return credential;
    }

    private Environment environment(Credential credential) {
        Environment environment = new Environment();
        environment.setName("environment");
        environment.setCredential(credential);
        environment.setCloudPlatform("AWS");
        environment.setRegions(new Json(Map.of("regions", Map.of())));
        environment.setLocation("eu-central-1");
        environment.setLocationDisplayName("Frankfurt");
        environment.setLongitude(8.68);
        environment.setLatitude(50.11);
        environment.setCreator("creator");
        environment.setAccountId("accountId");
        environment.setResourceCrn("environmentCrn");
        environment.setDefaultComputeCluster(new DefaultComputeCluster());
        return environment;
    }
}
