package com.sequenceiq.mock.salt.response;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.fasterxml.jackson.databind.JsonNode;
import com.sequenceiq.cloudbreak.orchestrator.salt.domain.ApplyResponse;
import com.sequenceiq.mock.clouderamanager.ClouderaManagerStoreService;

@ExtendWith(MockitoExtension.class)
class CmdRunSaltResponseTest {

    private static final String MOCK_UUID = "uuid";

    private static final String ROOT_DISK_SPACE_COMMAND = "df -k / | tail -1 | awk '{print $4}'";

    @Mock
    private ClouderaManagerStoreService clouderaManagerStoreService;

    @InjectMocks
    private CmdRunSaltResponse underTest;

    @Test
    void rootDiskSpaceIsAnsweredForEveryTargetWithoutConsultingClouderaManagerStore() throws Exception {
        List<String> targets = List.of("host-1.example.com", "host-2.example.com", "upscaled-host-3.example.com");
        Map<String, List<String>> params = Map.of(
                "tgt", targets,
                "arg", List.of(ROOT_DISK_SPACE_COMMAND));

        ApplyResponse response = (ApplyResponse) underTest.run(MOCK_UUID, params);

        Map<String, JsonNode> result = response.getResult().iterator().next();
        assertThat(result).containsOnlyKeys(targets);
        targets.forEach(target -> assertThat(result.get(target).asText()).isEqualTo(CmdRunSaltResponse.ONE_TB_IN_KB));
        verifyNoInteractions(clouderaManagerStoreService);
    }
}
