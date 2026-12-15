package com.sequenceiq.cloudbreak.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import jakarta.inject.Inject;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.envers.repository.support.EnversRevisionRepositoryFactoryBean;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.sequenceiq.cloudbreak.api.endpoint.v4.common.DetailedStackStatus;
import com.sequenceiq.cloudbreak.api.endpoint.v4.common.Status;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.base.ConfigStrategy;
import com.sequenceiq.cloudbreak.cloud.gcp.tag.CloudPlatformTagKeyNormalizerProvider;
import com.sequenceiq.cloudbreak.common.imdupdate.InstanceMetadataUpdateProperties;
import com.sequenceiq.cloudbreak.common.metrics.MetricService;
import com.sequenceiq.cloudbreak.common.service.Clock;
import com.sequenceiq.cloudbreak.common.service.TransactionMetricsService;
import com.sequenceiq.cloudbreak.common.service.TransactionService;
import com.sequenceiq.cloudbreak.converter.scheduler.StatusToPollGroupConverter;
import com.sequenceiq.cloudbreak.domain.stack.Database;
import com.sequenceiq.cloudbreak.domain.stack.Stack;
import com.sequenceiq.cloudbreak.domain.stack.StackStatus;
import com.sequenceiq.cloudbreak.domain.stack.cluster.Cluster;
import com.sequenceiq.cloudbreak.repository.cluster.ClusterRepository;
import com.sequenceiq.cloudbreak.service.StackUpdater;
import com.sequenceiq.cloudbreak.service.cluster.ClusterService;
import com.sequenceiq.cloudbreak.service.notification.StackNotificationService;
import com.sequenceiq.cloudbreak.service.secret.domain.Secret;
import com.sequenceiq.cloudbreak.service.securityconfig.SecurityConfigService;
import com.sequenceiq.cloudbreak.service.stack.StackService;
import com.sequenceiq.cloudbreak.usage.service.ProviderSyncStateChangeUsageSenderService;
import com.sequenceiq.cloudbreak.util.UsageLoggingUtil;

@EnableAutoConfiguration
@EntityScan(basePackages = {"com.sequenceiq.cloudbreak.repository",
        "com.sequenceiq.cloudbreak.domain",
        "com.sequenceiq.cloudbreak.workspace.repository",
        "com.sequenceiq.cloudbreak.workspace.model",
        "com.sequenceiq.flow.domain",
        "com.sequenceiq.cloudbreak.ha.domain"
})
@EnableJpaRepositories(repositoryFactoryBeanClass = EnversRevisionRepositoryFactoryBean.class)
@DataJpaTest
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({StackUpdater.class, StatusToPollGroupConverter.class, TransactionService.class, TransactionMetricsService.class, Clock.class})
@MockitoBean(types = {StackNotificationService.class, SecurityConfigService.class, UsageLoggingUtil.class, InstanceMetadataUpdateProperties.class,
        ProviderSyncStateChangeUsageSenderService.class, CloudPlatformTagKeyNormalizerProvider.class, MetricService.class})
class StackUpdaterJpaTest {

    private static final String SCALING_UP = "Scaling up host group: [worker]";

    private static final String UPSCALE_FINISHED = "Cluster upscale finished";

    @Inject
    private StackUpdater underTest;

    @Inject
    private StackRepository stackRepository;

    @Inject
    private ClusterRepository clusterRepository;

    @MockitoBean
    private StackService stackService;

    @MockitoBean
    private ClusterService clusterService;

    private Long stackId;

    private Long clusterId;

    @BeforeEach
    void setUp() {
        persistUpscalingStackWithCluster();
        when(stackService.getByIdWithTransaction(stackId)).thenAnswer(invocation -> stackRepository.findById(stackId).orElseThrow());
        when(stackService.save(any(Stack.class))).thenAnswer(invocation -> stackRepository.save(invocation.getArgument(0, Stack.class)));
    }

    @Test
    void statusUpdateCommitsStackAndDeprecatedClusterStatus() {
        when(clusterService.save(any(Cluster.class))).thenAnswer(invocation -> clusterRepository.save(invocation.getArgument(0, Cluster.class)));

        underTest.updateStackStatus(stackId, DetailedStackStatus.AVAILABLE, UPSCALE_FINISHED);

        assertThat(persistedStackStatus())
                .extracting(StackStatus::getStatus, StackStatus::getDetailedStackStatus, StackStatus::getStatusReason)
                .containsExactly(Status.AVAILABLE, DetailedStackStatus.AVAILABLE, UPSCALE_FINISHED);
        assertThat(persistedCluster())
                .extracting(Cluster::getStatus, Cluster::getStatusReason)
                .containsExactly(Status.AVAILABLE, UPSCALE_FINISHED);
    }

    @Test
    void failureAfterClusterStatusFlushRollsBackStackAndClusterStatus() {
        DataAccessResourceFailureException interruptedSave = new DataAccessResourceFailureException("Closed by interrupt");
        flushClusterThenFail(interruptedSave);

        assertThatThrownBy(() -> underTest.updateStackStatus(stackId, DetailedStackStatus.AVAILABLE, UPSCALE_FINISHED)).isSameAs(interruptedSave);

        assertThat(persistedStackStatus())
                .extracting(StackStatus::getStatus, StackStatus::getDetailedStackStatus, StackStatus::getStatusReason)
                .containsExactly(Status.UPDATE_IN_PROGRESS, DetailedStackStatus.UPSCALE_IN_PROGRESS, SCALING_UP);
        assertThat(persistedCluster())
                .extracting(Cluster::getStatus, Cluster::getStatusReason)
                .containsExactly(Status.UPDATE_IN_PROGRESS, SCALING_UP);
    }

    private void flushClusterThenFail(RuntimeException failure) {
        when(clusterService.save(any(Cluster.class))).thenAnswer(invocation -> {
            clusterRepository.saveAndFlush(invocation.getArgument(0, Cluster.class));
            throw failure;
        });
    }

    private void persistUpscalingStackWithCluster() {
        Stack stack = new Stack();
        stack.setDatabase(new Database());
        Stack savedStack = stackRepository.save(stack);
        savedStack.setStackStatus(new StackStatus(savedStack, Status.UPDATE_IN_PROGRESS, SCALING_UP, DetailedStackStatus.UPSCALE_IN_PROGRESS));
        stackId = stackRepository.save(savedStack).getId();
        clusterId = clusterRepository.save(upscalingCluster(savedStack)).getId();
    }

    private Cluster upscalingCluster(Stack stack) {
        Cluster cluster = new Cluster();
        cluster.setName("cluster");
        cluster.setStack(stack);
        cluster.setStatus(Status.UPDATE_IN_PROGRESS);
        cluster.setStatusReason(SCALING_UP);
        cluster.setConfigStrategy(ConfigStrategy.ALWAYS_APPLY_DONT_OVERRIDE_CUSTOM_VALUES);
        ReflectionTestUtils.setField(cluster, "extendedBlueprintText", new Secret("{}", "extended-blueprint-vault-path"));
        return cluster;
    }

    private StackStatus persistedStackStatus() {
        return stackRepository.findById(stackId).orElseThrow().getStackStatus();
    }

    private Cluster persistedCluster() {
        return clusterRepository.findById(clusterId).orElseThrow();
    }

    @Configuration
    static class TestConfig {
    }
}
