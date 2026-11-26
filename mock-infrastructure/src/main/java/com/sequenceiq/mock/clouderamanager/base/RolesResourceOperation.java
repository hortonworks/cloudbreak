package com.sequenceiq.mock.clouderamanager.base;

import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

import jakarta.inject.Inject;
import jakarta.validation.Valid;

import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;

import com.sequenceiq.mock.clouderamanager.ClouderaManagerStoreService;
import com.sequenceiq.mock.clouderamanager.ResponseCreatorComponent;
import com.sequenceiq.mock.swagger.model.ApiClusterTemplateService;
import com.sequenceiq.mock.swagger.model.ApiRole;
import com.sequenceiq.mock.swagger.model.ApiRoleList;
import com.sequenceiq.mock.swagger.model.ApiServiceRef;

@Controller
public class RolesResourceOperation {

    @Inject
    private ResponseCreatorComponent responseCreatorComponent;

    @Inject
    private ClouderaManagerStoreService clouderaManagerStoreService;

    public ResponseEntity<ApiRoleList> createRoles(String mockUuid, String clusterName, String serviceName, @Valid ApiRoleList body) {
        ApiRoleList roleList = new ApiRoleList().items(List.of(new ApiRole().name("role1").serviceRef(new ApiServiceRef().serviceName(serviceName))));
        return responseCreatorComponent.exec(roleList);
    }

    public ResponseEntity<ApiRole> deleteRole(String mockUuid, String clusterName, String roleName, String serviceName) {
        return responseCreatorComponent.exec(new ApiRole().name(roleName));
    }

    public ResponseEntity<String> getStandardError(String mockUuid, String clusterName, String roleName, String serviceName) {
        return responseCreatorComponent.exec(buildRoleStderr(serviceName, roleName));
    }

    /**
     * Builds a deterministic, role-aware standard error log. The service and role names are embedded so that a caller
     * fetching stderr for several roles gets a distinct body per role, while a realistic Java stack trace ending in a
     * {@code Caused by: ... Address already in use} line is preserved so the stderr-extraction assertions keep working.
     */
    static String buildRoleStderr(String serviceName, String roleName) {
        return "2026-11-23 10:15:42,001 ERROR org.apache.hadoop.hdfs.server.namenode.NameNode: "
                + "Failed to start role " + serviceName + "/" + roleName + ".\n"
                + "java.io.IOException: Failed on local exception\n"
                + "\tat org.apache.hadoop.ipc.Server.start(Server.java:1234)\n"
                + "Caused by: java.net.BindException: Address already in use by " + serviceName + "/" + roleName + "\n"
                + "\tat sun.nio.ch.Net.bind0(Native Method)\n";
    }

    public ResponseEntity<ApiRoleList> readRoles(String mockUuid, String clusterName, String serviceName, @Valid String filter, @Valid String view) {
        Optional<ApiClusterTemplateService> serviceOpt = clouderaManagerStoreService.getService(mockUuid, serviceName);
        ApiRoleList roleList = new ApiRoleList();
        if (serviceOpt.isPresent()) {
            List<ApiRole> apiRoleList = serviceOpt.get().getRoleConfigGroups().stream()
                    .map(r -> new ApiRole()
                            .name(r.getRefName())
                            .type(r.getRoleType())
                            .serviceRef(new ApiServiceRef().serviceName(serviceName)))
                    .collect(Collectors.toList());
            roleList.setItems(apiRoleList);
        }
        return responseCreatorComponent.exec(roleList);
    }
}
