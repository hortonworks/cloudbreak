package com.sequenceiq.maintenance.authorization;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.inject.Inject;
import jakarta.ws.rs.ForbiddenException;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.sequenceiq.authorization.resource.AuthorizationResourceAction;
import com.sequenceiq.authorization.service.UmsRightProvider;
import com.sequenceiq.cloudbreak.auth.ThreadBasedUserCrnProvider;
import com.sequenceiq.cloudbreak.auth.altus.GrpcUmsClient;
import com.sequenceiq.maintenance.api.model.MaintenanceScopeType;
import com.sequenceiq.maintenance.api.model.MaintenanceScopeTypes;
import com.sequenceiq.maintenance.service.MaintenanceWindowScheduleScopeValidator;

/**
 * Enforces authorization for maintenance window schedules and skip operations.
 * <p>
 * UMS mapping (see {@code maintenance-api/AUTH.md}, kept in sync with this class):
 * <ul>
 *   <li>TENANT read: power user <em>or</em> environment creator (account-level rights)</li>
 *   <li>TENANT write: power user (account-level right)</li>
 *   <li>ENVIRONMENT / DATAHUB / DATALAKE: one resource right on {@code scopeId}, chosen by access mode — describe for
 *       read, the corresponding write action for write</li>
 *   <li>FREEIPA: same rights as the FreeIPA service, evaluated on the stack's <em>parent environment</em> CRN
 *       (resolved from the FreeIPA resource CRN stored in {@code scopeId})</li>
 * </ul>
 * Callers must validate scope with {@link com.sequenceiq.maintenance.service.MaintenanceWindowScheduleService#validateScope}
 * (or {@link com.sequenceiq.maintenance.service.MaintenanceWindowScheduleScopeValidator}) before calling this class; this class assumes a
 * resource-scope {@code scopeId} is already a CRN belonging to the caller's account.
 */
@Service
public class MaintenanceWindowScheduleAuthorizationService {

    private static final Logger LOGGER = LoggerFactory.getLogger(MaintenanceWindowScheduleAuthorizationService.class);

    private static final List<AuthorizationResourceAction> TENANT_READ_ACCOUNT_ACTIONS = List.of(
            AuthorizationResourceAction.POWERUSER_ONLY,
            AuthorizationResourceAction.CREATE_ENVIRONMENT);

    private static final List<AuthorizationResourceAction> FREEIPA_READ_ACTIONS = List.of(
            AuthorizationResourceAction.REPAIR_FREEIPA,
            AuthorizationResourceAction.ADMIN_FREEIPA,
            AuthorizationResourceAction.DESCRIBE_ENVIRONMENT);

    private static final List<AuthorizationResourceAction> FREEIPA_WRITE_ACTIONS = List.of(
            AuthorizationResourceAction.ADMIN_FREEIPA,
            AuthorizationResourceAction.EDIT_ENVIRONMENT);

    private final GrpcUmsClient grpcUmsClient;

    private final UmsRightProvider umsRightProvider;

    private final FreeIpaEnvironmentCrnLookup freeIpaEnvironmentCrnLookup;

    private final MaintenanceWindowScheduleScopeValidator scopeValidator;

    @Inject
    public MaintenanceWindowScheduleAuthorizationService(
            GrpcUmsClient grpcUmsClient,
            UmsRightProvider umsRightProvider,
            FreeIpaEnvironmentCrnLookup freeIpaEnvironmentCrnLookup,
            MaintenanceWindowScheduleScopeValidator scopeValidator) {
        this.grpcUmsClient = grpcUmsClient;
        this.umsRightProvider = umsRightProvider;
        this.freeIpaEnvironmentCrnLookup = freeIpaEnvironmentCrnLookup;
        this.scopeValidator = scopeValidator;
    }

    public void authorize(MaintenanceScopeType scopeType, String scopeId, MaintenanceWindowScheduleAccessMode mode) {
        if (!canAccess(scopeType, scopeId, mode)) {
            throw new ForbiddenException(String.format(
                    "You have no right to %s maintenance window schedule for scope %s/%s",
                    mode.name().toLowerCase(Locale.ROOT), scopeType, scopeId));
        }
    }

    /**
     * "Resource scope, else tenant" authorization (see {@code maintenance-api/AUTH.md}): when {@code resourceCrn} is
     * present, derive its scope, validate it and authorize on that resource scope; otherwise authorize at tenant level
     * on {@code accountId}. The task/run list endpoints call this only for a scoped (resourceCrn-present) request; their
     * unscoped lists use {@link #filterReadableResourceCrns} instead, so an account-wide read is never granted by tenant
     * READ alone.
     */
    public void authorizeResourceCrnOrTenant(String accountId, String resourceCrn, MaintenanceWindowScheduleAccessMode mode) {
        MaintenanceScopeType scopeType = StringUtils.isNotBlank(resourceCrn)
                ? MaintenanceScopeTypes.fromResourceCrn(resourceCrn)
                : null;
        authorizeScopeOrTenant(accountId, scopeType, resourceCrn, mode);
    }

    /**
     * Variant of {@link #authorizeResourceCrnOrTenant} for callers that already know the scope type (e.g. the schedule
     * preview, whose {@code scopeType} comes from the request rather than from a resource CRN). When {@code scopeId} is
     * present, validate the {@code scopeType}/{@code scopeId} pair and authorize on that resource scope; otherwise
     * authorize at tenant level on {@code accountId}.
     */
    public void authorizeScopeOrTenant(
            String accountId, MaintenanceScopeType scopeType, String scopeId, MaintenanceWindowScheduleAccessMode mode) {
        if (StringUtils.isNotBlank(scopeId)) {
            scopeValidator.validate(scopeType, scopeId, accountId);
            authorize(scopeType, scopeId, mode);
        } else {
            authorize(MaintenanceScopeType.TENANT, accountId, mode);
        }
    }

    public boolean canAccess(MaintenanceScopeType scopeType, String scopeId, MaintenanceWindowScheduleAccessMode mode) {
        String userCrn = ThreadBasedUserCrnProvider.getUserCrn();
        if (scopeType == MaintenanceScopeType.TENANT) {
            return canAccessTenant(userCrn, mode);
        }
        Optional<String> resourceCrnForUms = resourceCrnForUms(scopeType, scopeId);
        if (resourceCrnForUms.isEmpty()) {
            return false;
        }
        return hasAnyResourceRight(userCrn, resourceCrnForUms.get(), resourceActions(scopeType, mode));
    }

    /**
     * Resolves read access for many scopes using one UMS call per distinct action rather than one per scope, so an
     * unscoped list does not fan out into N serial gRPC round trips.
     * <p>
     * TENANT scopes are decided by a single account-right lookup and are not batched.
     *
     * @return the subset of {@code scopes} the caller may read
     */
    public Set<MaintenanceScopeKey> filterReadable(Collection<MaintenanceScopeKey> scopes) {
        String userCrn = ThreadBasedUserCrnProvider.getUserCrn();
        Set<MaintenanceScopeKey> readable = new LinkedHashSet<>();
        Map<AuthorizationResourceAction, List<String>> scopeIdsByAction = new HashMap<>();
        Map<MaintenanceScopeKey, String> freeIpaEnvironmentCrnByScope = new HashMap<>();
        collectScopesForBatchRead(userCrn, scopes, readable, scopeIdsByAction, freeIpaEnvironmentCrnByScope);
        Map<AuthorizationResourceAction, Map<String, Boolean>> resultsByAction = batchReadResults(userCrn, scopeIdsByAction);
        addReadableResourceScopes(scopes, readable, freeIpaEnvironmentCrnByScope, resultsByAction);
        return readable;
    }

    /**
     * Returns the subset of resource CRNs the caller may READ, so the unscoped task/run list can be constrained to
     * authorized resources in the DB query (and count) rather than granting account-wide reads via tenant READ. Each
     * CRN's scope type is derived from the CRN, then readability is resolved with the same batched check as
     * {@link #filterReadable}. CRNs that are not a recognized maintenance resource scope are dropped (treated as not
     * readable) and logged, so an unexpected row can never widen the result set.
     */
    public Set<String> filterReadableResourceCrns(Collection<String> resourceCrns) {
        Map<MaintenanceScopeKey, String> crnByScope = new LinkedHashMap<>();
        for (String resourceCrn : resourceCrns) {
            try {
                crnByScope.put(new MaintenanceScopeKey(MaintenanceScopeTypes.fromResourceCrn(resourceCrn), resourceCrn), resourceCrn);
            } catch (RuntimeException e) {
                LOGGER.warn("Skipping maintenance resource CRN with unrecognized scope while filtering readable resources: {}", resourceCrn);
            }
        }
        return filterReadable(crnByScope.keySet()).stream()
                .map(crnByScope::get)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private void collectScopesForBatchRead(
            String userCrn,
            Collection<MaintenanceScopeKey> scopes,
            Set<MaintenanceScopeKey> readable,
            Map<AuthorizationResourceAction, List<String>> scopeIdsByAction,
            Map<MaintenanceScopeKey, String> freeIpaEnvironmentCrnByScope) {
        for (MaintenanceScopeKey scope : scopes) {
            if (scope.scopeType() == MaintenanceScopeType.TENANT) {
                if (canAccessTenant(userCrn, MaintenanceWindowScheduleAccessMode.READ)) {
                    readable.add(scope);
                }
                continue;
            }
            Optional<String> resourceCrnForUms = resourceCrnForUms(scope.scopeType(), scope.scopeId());
            if (resourceCrnForUms.isEmpty()) {
                continue;
            }
            if (scope.scopeType() == MaintenanceScopeType.FREEIPA) {
                freeIpaEnvironmentCrnByScope.put(scope, resourceCrnForUms.get());
            }
            for (AuthorizationResourceAction action : readActions(scope)) {
                scopeIdsByAction.computeIfAbsent(action, ignored -> new ArrayList<>()).add(resourceCrnForUms.get());
            }
        }
    }

    private Map<AuthorizationResourceAction, Map<String, Boolean>> batchReadResults(
            String userCrn, Map<AuthorizationResourceAction, List<String>> scopeIdsByAction) {
        Map<AuthorizationResourceAction, Map<String, Boolean>> resultsByAction = new HashMap<>();
        scopeIdsByAction.forEach((action, scopeIds) -> resultsByAction.put(action, hasRights(userCrn, scopeIds, action)));
        return resultsByAction;
    }

    private void addReadableResourceScopes(
            Collection<MaintenanceScopeKey> scopes,
            Set<MaintenanceScopeKey> readable,
            Map<MaintenanceScopeKey, String> freeIpaEnvironmentCrnByScope,
            Map<AuthorizationResourceAction, Map<String, Boolean>> resultsByAction) {
        for (MaintenanceScopeKey scope : scopes) {
            if (scope.scopeType() == MaintenanceScopeType.TENANT) {
                continue;
            }
            Optional<String> resourceCrnForUms = resolvedResourceCrnForBatchRead(scope, freeIpaEnvironmentCrnByScope);
            if (resourceCrnForUms.isEmpty() || !hasAnyReadRight(scope, resourceCrnForUms.get(), resultsByAction)) {
                continue;
            }
            readable.add(scope);
        }
    }

    private Optional<String> resolvedResourceCrnForBatchRead(
            MaintenanceScopeKey scope, Map<MaintenanceScopeKey, String> freeIpaEnvironmentCrnByScope) {
        if (scope.scopeType() == MaintenanceScopeType.FREEIPA) {
            return Optional.ofNullable(freeIpaEnvironmentCrnByScope.get(scope));
        }
        return resourceCrnForUms(scope.scopeType(), scope.scopeId());
    }

    private boolean hasAnyReadRight(
            MaintenanceScopeKey scope,
            String resourceCrnForUms,
            Map<AuthorizationResourceAction, Map<String, Boolean>> resultsByAction) {
        return readActions(scope).stream()
                .anyMatch(action -> resultsByAction.getOrDefault(action, Map.of())
                        .getOrDefault(resourceCrnForUms, Boolean.FALSE));
    }

    private Optional<String> resourceCrnForUms(MaintenanceScopeType scopeType, String scopeId) {
        if (scopeType != MaintenanceScopeType.FREEIPA) {
            return Optional.of(scopeId);
        }
        return freeIpaEnvironmentCrnLookup.lookupEnvironmentCrn(scopeId, ThreadBasedUserCrnProvider.getAccountId());
    }

    private static List<AuthorizationResourceAction> readActions(MaintenanceScopeKey scope) {
        return resourceActions(scope.scopeType(), MaintenanceWindowScheduleAccessMode.READ);
    }

    private static List<AuthorizationResourceAction> resourceActions(
            MaintenanceScopeType scopeType, MaintenanceWindowScheduleAccessMode mode) {
        boolean read = mode == MaintenanceWindowScheduleAccessMode.READ;
        return switch (scopeType) {
            case ENVIRONMENT -> List.of(read
                    ? AuthorizationResourceAction.DESCRIBE_ENVIRONMENT
                    : AuthorizationResourceAction.EDIT_ENVIRONMENT);
            case DATAHUB -> List.of(read
                    ? AuthorizationResourceAction.DESCRIBE_DATAHUB
                    : AuthorizationResourceAction.UPGRADE_DATAHUB);
            case DATALAKE -> List.of(read
                    ? AuthorizationResourceAction.DESCRIBE_DATALAKE
                    : AuthorizationResourceAction.MODIFY_DATALAKE);
            case FREEIPA -> read ? FREEIPA_READ_ACTIONS : FREEIPA_WRITE_ACTIONS;
            case TENANT -> throw new IllegalArgumentException(
                    "TENANT scope is authorized by account right, not resource right");
        };
    }

    private boolean canAccessTenant(String userCrn, MaintenanceWindowScheduleAccessMode mode) {
        if (mode == MaintenanceWindowScheduleAccessMode.READ) {
            return hasAnyAccountRight(userCrn, TENANT_READ_ACCOUNT_ACTIONS);
        }
        return hasAccountRight(userCrn, AuthorizationResourceAction.POWERUSER_ONLY);
    }

    private boolean hasAnyResourceRight(String userCrn, String resourceCrn, List<AuthorizationResourceAction> actions) {
        return actions.stream().anyMatch(action -> hasResourceRight(userCrn, resourceCrn, action));
    }

    private boolean hasAnyAccountRight(String userCrn, List<AuthorizationResourceAction> actions) {
        return actions.stream().anyMatch(action -> hasAccountRight(userCrn, action));
    }

    private boolean hasAccountRight(String userCrn, AuthorizationResourceAction action) {
        return grpcUmsClient.checkAccountRight(userCrn, umsRightProvider.getRight(action));
    }

    private boolean hasResourceRight(String userCrn, String resourceCrn, AuthorizationResourceAction action) {
        return grpcUmsClient.checkResourceRight(userCrn, umsRightProvider.getRight(action), resourceCrn);
    }

    private Map<String, Boolean> hasRights(String userCrn, List<String> resourceCrns, AuthorizationResourceAction action) {
        return grpcUmsClient.hasRights(userCrn, resourceCrns, umsRightProvider.getRight(action));
    }
}
