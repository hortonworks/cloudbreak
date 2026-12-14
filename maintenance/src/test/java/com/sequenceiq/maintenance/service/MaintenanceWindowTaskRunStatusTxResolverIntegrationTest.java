package com.sequenceiq.maintenance.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

import com.sequenceiq.cloudbreak.common.service.Clock;
import com.sequenceiq.maintenance.MaintenanceJpaTest;
import com.sequenceiq.maintenance.api.v1.task.model.request.MaintenanceWindowTaskListParams;
import com.sequenceiq.maintenance.api.v1.task.model.request.MaintenanceWindowTaskRequest;
import com.sequenceiq.maintenance.api.v1.task.model.response.MaintenanceWindowTaskResponse;
import com.sequenceiq.maintenance.repository.MaintenanceWindowTaskRepository;
import com.sequenceiq.maintenance.util.MaintenanceTaskResourceScope;

/**
 * Proves the best-effort run-status derivation does not poison the caller's transaction: a failing lookup (emulated by
 * marking the current transaction rollback-only, exactly as a failed JPA query would) rolls back only the nested
 * derivation transaction, so the {@code @Transactional} list still commits and degrades the task to NOT_STARTED instead
 * of failing the whole response with {@code UnexpectedRollbackException}.
 */
@MaintenanceJpaTest
@Import({
        MaintenanceWindowTaskService.class,
        MaintenanceWindowTaskRegistrationTxService.class,
        MaintenanceWindowTaskValidator.class,
        MaintenanceWindowTaskConverter.class,
        MaintenanceTaskResourceScope.class,
        MaintenanceWindowTaskRunStatusResolver.class,
        MaintenanceWindowTaskRunStatusTxResolver.class,
        MaintenanceOccurrenceCalculator.class
})
@Sql(scripts = "/sql/maintenance_window_task_one_active_per_work_item.sql", executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class MaintenanceWindowTaskRunStatusTxResolverIntegrationTest {

    private static final String ACCOUNT_ID = "acc-1";

    private static final String ACTOR = "crn:altus:iam:us-west-1:acc-1:user:1";

    private static final String ENV_CRN = "crn:cdp:environments:us-west-1:acc-1:environment:env-1";

    private static final String DATAHUB_CRN = "crn:cdp:datahub:us-west-1:acc-1:cluster:dh-1";

    private static final long NOW = 1_735_689_600_000L;

    @Autowired
    private MaintenanceWindowTaskRepository taskRepository;

    @Autowired
    private MaintenanceWindowTaskService taskService;

    @MockitoBean
    private Clock clock;

    @MockitoBean
    private MaintenanceWindowScheduleEligibilityService eligibilityService;

    @BeforeEach
    void setUp() {
        taskRepository.deleteAll();
        when(clock.getCurrentTimeMillis()).thenReturn(NOW);
        when(eligibilityService.resolveEffectiveSchedule(any())).thenAnswer(invocation -> {
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            throw new IllegalStateException("simulated failing query");
        });
    }

    @Test
    void listCommitsAndDegradesWhenDerivationFails() {
        taskService.register(request(), ACCOUNT_ID, ACTOR);

        Pageable pageable = PageRequest.of(0, 50, Sort.by(Sort.Direction.DESC, "createdAt", "id"));
        Page<MaintenanceWindowTaskResponse>[] page = new Page[1];
        assertThatCode(() -> page[0] = taskService.list(ACCOUNT_ID, new MaintenanceWindowTaskListParams(), pageable))
                .doesNotThrowAnyException();

        assertThat(page[0].getContent()).hasSize(1);
        assertThat(page[0].getContent().get(0).getRunStatus()).isEqualTo("NOT_STARTED");
    }

    private MaintenanceWindowTaskRequest request() {
        MaintenanceWindowTaskRequest request = new MaintenanceWindowTaskRequest();
        request.setResourceCrn(DATAHUB_CRN);
        request.setEnvironmentCrn(ENV_CRN);
        request.setTaskType("secret-rotation");
        request.setWorkItemId("secret-1");
        request.setTaskKind("EVERY_WINDOW");
        request.setSubmitterService("cloudbreak");
        request.setExecutionRef(Map.of("type", "http", "url", "http://example/execute"));
        request.setTaskPayload(Map.of("secretId", "secret-1"));
        request.setPriority(200);
        request.setRetryWithinOccurrence(true);
        request.setMaxAttemptsPerOccurrence(3);
        request.setRetryCooldownMinutes(5);
        return request;
    }
}
