package com.sequenceiq.maintenance.dispatcher.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.introspect.BeanPropertyDefinition;
import com.sequenceiq.cloudbreak.common.json.JsonUtil;
import com.sequenceiq.maintenance.api.execution.model.MaintenanceTaskDispatchRequestBase;

/**
 * End-to-end wire-contract check: the JSON the maintenance dispatcher produces ({@link MaintenanceTaskDispatchRequest})
 * must deserialize into every submitter's consumer DTO - Cloudbreak, Data Lake and FreeIPA - and re-serialize to the
 * exact same JSON. The submitter services never see the producer record, so the {@code maintenance} module, which
 * depends on all three {@code *-api} modules, is the only place this round trip can be verified. Both directions of
 * drift are covered:
 * <ul>
 *     <li>A field on the producer but not a consumer is dropped by {@code @JsonIgnoreProperties(ignoreUnknown = true)},
 *     so it is missing from the consumer's re-serialized JSON and the map comparison fails.</li>
 *     <li>A field on a consumer but not the producer is null after deserialization and dropped by
 *     {@code @JsonInclude(NON_NULL)}, so the maps still match - the declared-property comparison catches it.</li>
 * </ul>
 */
class MaintenanceTaskDispatchRequestContractTest {

    private static final List<Class<? extends MaintenanceTaskDispatchRequestBase>> CONSUMER_DTOS = List.of(
            com.sequenceiq.cloudbreak.api.v1.maintenance.model.MaintenanceTaskDispatchRequest.class,
            com.sequenceiq.sdx.api.v1.maintenance.model.MaintenanceTaskDispatchRequest.class,
            com.sequenceiq.freeipa.api.v1.maintenance.model.MaintenanceTaskDispatchRequest.class);

    @Test
    void producerPayloadRoundTripsThroughEverySubmitterConsumerDtoWithoutDrift() throws Exception {
        MaintenanceTaskDispatchRequest producer = new MaintenanceTaskDispatchRequest(
                7L, 99L, "99:2", 2, "acc-12345", "crn:cdp:datahub:us-west-1:acc-12345:cluster:my-dh",
                "SECRET_ROTATION", "SALT_PASSWORD", "ONE_SHOT", Map.of("secretNames", List.of("SALT_PASSWORD")),
                42L, "42:v1", 1000L, 2000L);
        ObjectMapper mapper = new ObjectMapper();
        String producerJson = JsonUtil.writeValueAsString(producer);
        Map<String, Object> producerFields = JsonUtil.readValue(producerJson, Map.class);

        // Pin the snake_case wire format once, centrally: the consumer round-trip below only proves producer and
        // consumers agree, so a coordinated rename on both sides would otherwise pass while breaking the wire.
        assertThat(producerFields).containsOnlyKeys(
                "task_id", "run_id", "idempotency_key", "attempt", "account_id", "resource_crn", "task_type",
                "work_item_id", "task_kind", "task_payload", "maintenance_schedule_id", "policy_revision",
                "window_start", "window_end");

        // Every record component must be populated (non-null) here: @JsonInclude(NON_NULL) drops a null field from the
        // JSON, so a newly added producer component left null would otherwise slip past all the checks below.
        assertThat(producerFields).hasSameSizeAs(MaintenanceTaskDispatchRequest.class.getRecordComponents());

        for (Class<? extends MaintenanceTaskDispatchRequestBase> consumerType : CONSUMER_DTOS) {
            MaintenanceTaskDispatchRequestBase consumer = JsonUtil.readValue(producerJson, consumerType);
            Map<String, Object> consumerFields = JsonUtil.readValue(JsonUtil.writeValueAsString(consumer), Map.class);

            // producer -> consumer: every producer field survives the round trip (none silently dropped).
            assertThat(consumerFields)
                    .as("%s must carry every maintenance dispatch field without drift", consumerType.getName())
                    .isEqualTo(producerFields);

            // consumer -> producer: the consumer declares no wire field the producer does not emit. A consumer-only
            // field is null here and dropped by @JsonInclude(NON_NULL), so the map compare above cannot see it.
            Set<String> consumerProperties = mapper.getSerializationConfig()
                    .introspect(mapper.constructType(consumerType))
                    .findProperties().stream()
                    .map(BeanPropertyDefinition::getName)
                    .collect(Collectors.toSet());
            assertThat(consumerProperties)
                    .as("%s must not declare wire fields the producer does not emit", consumerType.getName())
                    .isEqualTo(producerFields.keySet());
        }
    }
}
