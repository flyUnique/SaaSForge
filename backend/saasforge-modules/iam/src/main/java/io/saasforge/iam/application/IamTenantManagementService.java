package io.saasforge.iam.application;

import io.saasforge.iam.core.access.IamRole;
import io.saasforge.iam.core.access.IamScopeChangeSource;
import io.saasforge.iam.core.access.IamUserRoleGrant;
import io.saasforge.iam.core.app.IamApp;
import io.saasforge.iam.core.app.IamTenantAppGrant;
import io.saasforge.iam.core.organization.IamOrgStatus;
import io.saasforge.iam.core.organization.IamOrgType;
import io.saasforge.iam.core.organization.IamOrgUnit;
import io.saasforge.iam.core.tenant.IamTenant;
import io.saasforge.iam.core.tenant.IamTenantIsolationMode;
import io.saasforge.iam.core.tenant.IamTenantStatus;
import io.saasforge.iam.core.tenant.IamTenantType;
import io.saasforge.iam.core.tenant.IamUserTenant;
import io.saasforge.iam.core.tenant.IamUserTenantStatus;
import io.saasforge.iam.core.user.IamUser;
import io.saasforge.iam.core.user.IamUserStatus;
import io.saasforge.iam.core.user.IamUserType;
import io.saasforge.iam.port.IamAccessRepository;
import io.saasforge.iam.port.IamAppRepository;
import io.saasforge.iam.port.IamOrganizationRepository;
import io.saasforge.iam.port.IamTenantRepository;
import io.saasforge.iam.port.IamTenantDeletionGuard;
import io.saasforge.iam.port.IamTenantCandidatePage;
import io.saasforge.iam.port.IamTenantAppInitializationTrigger;
import io.saasforge.iam.port.IamUserRepository;
import io.saasforge.iam.port.IamUserSearchPage;
import io.saasforge.iam.port.IamUserTenantRepository;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import io.saasforge.security.TenantIds;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

public class IamTenantManagementService {

    private static final String ROOT_ORG_CODE = "ROOT";
    private static final String ROOT_ORG_NAME = "全公司";
    private static final String SUPER_ADMIN_ROLE_CODE = "SUPER_ADMIN";
    private static final String APP_STATUS_ACTIVE = "ACTIVE";
    private static final Logger log = LoggerFactory.getLogger(IamTenantManagementService.class);

    private final IamTenantRepository tenantRepository;
    private final IamAppRepository appRepository;
    private final IamUserTenantRepository membershipRepository;
    private final IamUserRepository userRepository;
    private final IamOrganizationRepository organizationRepository;
    private final IamAccessRepository accessRepository;
    private final IamAccessManagementService accessManagementService;
    private final IamOrganizationManagementService organizationManagementService;
    private final IamTenantAppInitializationTrigger initializationTrigger;
    private final List<IamTenantDeletionGuard> deletionGuards;
    private final Supplier<Long> idSupplier;
    private final Clock clock;

    public IamTenantManagementService(
            IamTenantRepository tenantRepository,
            IamAppRepository appRepository,
            IamUserTenantRepository membershipRepository,
            IamUserRepository userRepository,
            IamOrganizationRepository organizationRepository,
            IamAccessRepository accessRepository,
            IamAccessManagementService accessManagementService,
            IamOrganizationManagementService organizationManagementService,
            IamTenantAppInitializationTrigger initializationTrigger,
            List<IamTenantDeletionGuard> deletionGuards,
            Supplier<Long> idSupplier,
            Clock clock
    ) {
        this.tenantRepository = Objects.requireNonNull(tenantRepository, "tenantRepository must not be null");
        this.appRepository = Objects.requireNonNull(appRepository, "appRepository must not be null");
        this.membershipRepository = Objects.requireNonNull(
                membershipRepository,
                "membershipRepository must not be null"
        );
        this.userRepository = Objects.requireNonNull(userRepository, "userRepository must not be null");
        this.organizationRepository = Objects.requireNonNull(
                organizationRepository,
                "organizationRepository must not be null"
        );
        this.accessRepository = Objects.requireNonNull(accessRepository, "accessRepository must not be null");
        this.accessManagementService = Objects.requireNonNull(
                accessManagementService,
                "accessManagementService must not be null"
        );
        this.organizationManagementService = Objects.requireNonNull(
                organizationManagementService,
                "organizationManagementService must not be null"
        );
        this.initializationTrigger = Objects.requireNonNull(
                initializationTrigger,
                "initializationTrigger must not be null"
        );
        this.deletionGuards = List.copyOf(Objects.requireNonNull(deletionGuards, "deletionGuards must not be null"));
        this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public void requireAdminTenant(SecurityContext context) {
        Objects.requireNonNull(context, "context must not be null");
        TenantContext tenantContext = context.tenantContext();
        if (tenantContext == null || !"ADMIN".equals(tenantContext.tenantType())) {
            throw IamTenantManagementException.adminRequired();
        }
    }

    public List<IamApp> listApps(SecurityContext context) {
        requireAdminTenant(context);
        return appRepository.findActiveApps();
    }

    public List<IamManagedTenantView> listTenants(SecurityContext context) {
        requireAdminTenant(context);
        return tenantRepository.findAll().stream()
                .map(this::toView)
                .toList();
    }

    public IamTenantCandidatePage searchTenantCandidates(
            SecurityContext context, String keyword, List<Long> ids, int pageNo, int pageSize
    ) {
        requireAdminTenant(context);
        Long appId = Objects.requireNonNull(context.appContext(), "appContext must not be null").appId();
        if (pageNo < 1 || pageSize < 1 || pageSize > 100) {
            throw new IllegalArgumentException("Invalid tenant candidate page");
        }
        String normalizedKeyword = keyword == null || keyword.isBlank() ? null : keyword.trim();
        if (normalizedKeyword != null && normalizedKeyword.length() > 100) {
            throw new IllegalArgumentException("keyword must not exceed 100 characters");
        }
        if (ids != null && (ids.size() > 100 || ids.stream().anyMatch(id -> id == null || id <= 0))) {
            throw new IllegalArgumentException("ids must contain at most 100 positive tenant IDs");
        }
        List<Long> selectedIds = ids == null ? List.of() : ids.stream().distinct().toList();
        return tenantRepository.pageCandidates(appId, normalizedKeyword, selectedIds, (long) (pageNo - 1) * pageSize, pageSize);
    }

    @Transactional
    public IamManagedTenantView createTenant(SecurityContext context, CreateManagedTenantCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        requireAdminTenant(context);
        if (tenantRepository.findByCode(command.tenantCode()).isPresent()) {
            throw IamTenantManagementException.duplicateCode(command.tenantCode());
        }
        List<IamApp> apps = requireActiveApps(command.appIds());
        Instant now = clock.instant();
        Long tenantId = nextId();
        IamTenant tenant = new IamTenant(
                tenantId,
                command.tenantCode(),
                command.tenantName(),
                command.tenantType(),
                command.status(),
                IamTenantIsolationMode.SHARED_SCHEMA,
                now,
                now
        );
        tenantRepository.save(tenant);
        List<IamTenantAppGrant> grants = replaceActiveGrants(tenantId, apps, now);

        Long orgId = nextId();
        organizationRepository.saveOrgUnit(new IamOrgUnit(
                tenantId,
                orgId,
                null,
                ROOT_ORG_CODE,
                ROOT_ORG_NAME,
                IamOrgType.PLATFORM,
                "/" + orgId,
                0,
                0,
                null,
                IamOrgStatus.ACTIVE,
                now,
                now
        ));

        IamRole superAdmin = accessManagementService.createRole(new CreateRoleCommand(
                tenantId,
                SUPER_ADMIN_ROLE_CODE,
                "超级管理员",
                IamUserType.INTERNAL,
                "内置超级管理员角色"
        ));

        Long operatorUserId = context.actor().actorId();
        membershipRepository.save(new IamUserTenant(
                nextId(),
                operatorUserId,
                tenantId,
                IamUserTenantStatus.ACTIVE,
                now,
                now
        ));
        organizationManagementService.assignOrgMember(new AssignOrgMemberCommand(
                tenantId,
                orgId,
                operatorUserId,
                null,
                true,
                false
        ));
        accessManagementService.addRoleUsers(new AddRoleUsersCommand(
                tenantId,
                superAdmin.roleId(),
                List.of(operatorUserId)
        ));

        log.info(
                "iamManagedTenantCreated tenantId={} tenantCode={} operatorUserId={} appCount={}",
                tenantId,
                tenant.tenantCode(),
                operatorUserId,
                grants.size()
        );
        initializationTrigger.submitInitializations(context, tenantId, apps, "TENANT_CREATED");
        return toView(tenant, grants, apps);
    }

    @Transactional
    public IamManagedTenantView updateTenant(SecurityContext context, UpdateManagedTenantCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        requireAdminTenant(context);
        IamTenant tenant = tenantRepository.findById(command.tenantId())
                .orElseThrow(() -> IamTenantManagementException.notFound(command.tenantId()));
        if (isBuiltin(tenant)
                && (command.tenantType() != tenant.tenantType() || command.status() != IamTenantStatus.ACTIVE)) {
            throw IamTenantManagementException.builtinProtected();
        }
        if (!isBuiltin(tenant) && command.tenantType() == IamTenantType.ADMIN) {
            throw IamTenantManagementException.invalidType();
        }
        requireCurrentTenantStillUsable(context, command);
        List<IamApp> apps = requireActiveApps(command.appIds());
        Instant now = clock.instant();
        tenant = tenant.withProfile(command.tenantName(), command.tenantType(), command.status(), now);
        tenantRepository.save(tenant);
        List<IamTenantAppGrant> grants = replaceActiveGrants(tenant.tenantId(), apps, now);
        log.info(
                "iamManagedTenantUpdated tenantId={} tenantCode={} status={} appCount={}",
                tenant.tenantId(),
                tenant.tenantCode(),
                tenant.status(),
                grants.size()
        );
        initializationTrigger.submitInitializations(context, tenant.tenantId(), apps, "TENANT_APP_CHANGED");
        return toView(tenant, grants, apps);
    }

    @Transactional
    public void deleteTenant(SecurityContext context, DeleteManagedTenantCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        requireAdminTenant(context);
        Long tenantId = command.tenantId();
        if (TenantIds.DEFAULT_ADMIN_TENANT_ID.equals(tenantId)) {
            throw IamTenantManagementException.builtinProtected();
        }
        if (context.isCurrentTenant(tenantId)) {
            throw IamTenantManagementException.currentTenantProtected();
        }
        IamTenant tenant = tenantRepository.findById(tenantId)
                .orElseThrow(() -> IamTenantManagementException.notFound(tenantId));
        deletionGuards.forEach(guard -> guard.requireDeletable(tenantId));
        requireDeletable(tenantId);
        deletionGuards.forEach(guard -> guard.removeDisposableData(tenantId));

        List<IamOrgUnit> orgUnits = List.copyOf(organizationRepository.findOrgUnits(tenantId));
        for (IamOrgUnit orgUnit : orgUnits) {
            organizationRepository.deleteOrgMembersByOrgId(tenantId, orgUnit.orgId());
        }
        for (IamOrgUnit orgUnit : orgUnits) {
            organizationRepository.deleteOrgUnit(tenantId, orgUnit.orgId());
        }
        accessRepository.deleteUserRolesByTenantId(tenantId);
        for (IamRole role : List.copyOf(accessRepository.findRoles(tenantId))) {
            accessRepository.lockRoleById(tenantId, role.roleId()).ifPresent(locked ->
                    accessRepository.deleteRole(tenantId, locked.roleId(), IamScopeChangeSource.user(context, tenantId,
                            IamScopeChangeSource.Origin.TENANT_DELETION, clock.instant())));
        }
        membershipRepository.deleteByTenantId(tenantId);
        appRepository.deleteGrantsByTenantId(tenantId);
        tenantRepository.delete(tenantId);
        log.info("iamManagedTenantDeleted tenantId={} tenantCode={}", tenantId, tenant.tenantCode());
    }

    public List<IamManagedTenantUserView> listTenantUsers(SecurityContext context, Long tenantId) {
        requireAdminTenant(context);
        requireExistingTenant(tenantId);
        return membershipRepository.findByTenantId(tenantId).stream()
                .filter(IamUserTenant::active)
                .map(membership -> userRepository.findById(membership.userId())
                        .map(user -> toUserView(user, membership.updatedAt()))
                        .orElse(null))
                .filter(Objects::nonNull)
                .toList();
    }

    public IamManagedTenantUserCandidatePage searchTenantUserCandidates(
            SecurityContext context,
            Long tenantId,
            String keyword,
            int pageNo,
            int pageSize
    ) {
        requireAdminTenant(context);
        requireExistingTenant(tenantId);
        if (pageNo < 1) {
            throw new IllegalArgumentException("pageNo must be greater than or equal to 1");
        }
        if (pageSize < 1 || pageSize > IamRoleUserQuery.MAX_PAGE_SIZE) {
            throw new IllegalArgumentException("pageSize must be between 1 and " + IamRoleUserQuery.MAX_PAGE_SIZE);
        }
        String trimmed = keyword == null ? "" : keyword.trim();
        Map<Long, Instant> boundAtByUserId = membershipRepository.findByTenantId(tenantId).stream()
                .filter(IamUserTenant::active)
                .collect(Collectors.toMap(
                        IamUserTenant::userId,
                        IamUserTenant::updatedAt,
                        (left, right) -> left,
                        LinkedHashMap::new
                ));
        IamUserSearchPage page = userRepository.pageActive(
                trimmed,
                (long) (pageNo - 1) * pageSize,
                pageSize
        );
        return new IamManagedTenantUserCandidatePage(
                page.items().stream()
                        .map(user -> toCandidateView(user, boundAtByUserId.get(user.userId())))
                        .toList(),
                page.total()
        );
    }

    @Transactional
    public void bindTenantUsers(SecurityContext context, BindManagedTenantUsersCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        requireAdminTenant(context);
        requireExistingTenant(command.tenantId());
        Instant now = clock.instant();
        for (Long userId : command.userIds()) {
            IamUser user = userRepository.findById(userId)
                    .filter(value -> value.status() == IamUserStatus.ACTIVE)
                    .orElseThrow(IamTenantManagementException::userNotFound);
            Optional<IamUserTenant> existing = membershipRepository.find(user.userId(), command.tenantId());
            if (existing.isEmpty()) {
                membershipRepository.save(new IamUserTenant(
                        nextId(),
                        user.userId(),
                        command.tenantId(),
                        IamUserTenantStatus.ACTIVE,
                        now,
                        now
                ));
            } else {
                IamUserTenant membership = existing.get();
                if (membership.active()) {
                    throw IamTenantManagementException.alreadyBound(user.userId());
                }
                membershipRepository.save(membership.withStatus(IamUserTenantStatus.ACTIVE, now));
            }
            if (command.grantSuperAdmin()) {
                grantTenantSuperAdmin(command.tenantId(), user.userId(), now);
            }
        }
    }

    @Transactional
    public void unbindTenantUser(SecurityContext context, UnbindManagedTenantUserCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        requireAdminTenant(context);
        requireExistingTenant(command.tenantId());
        if (command.userId().equals(context.actor().actorId())
                && command.tenantId().equals(context.tenantId())) {
            throw IamTenantManagementException.selfUnbind();
        }
        IamUserTenant membership = membershipRepository.find(command.userId(), command.tenantId())
                .orElseThrow(() -> IamTenantManagementException.notBound(command.userId()));
        membershipRepository.save(membership.withStatus(IamUserTenantStatus.DISABLED, clock.instant()));
        organizationRepository.deleteOrgMembersByUserId(command.tenantId(), command.userId());
        accessRepository.replaceUserRoles(command.tenantId(), command.userId(), List.of());
    }

    private void grantTenantSuperAdmin(Long tenantId, Long userId, Instant now) {
        IamRole role = accessRepository.findRoles(tenantId).stream()
                .filter(value -> SUPER_ADMIN_ROLE_CODE.equals(value.roleCode()))
                .findFirst()
                .orElseGet(() -> accessManagementService.createRole(new CreateRoleCommand(
                        tenantId,
                        SUPER_ADMIN_ROLE_CODE,
                        "超级管理员",
                        IamUserType.INTERNAL,
                        "内置超级管理员角色"
                )));
        accessRepository.addUserRoles(List.of(new IamUserRoleGrant(
                tenantId,
                nextId(),
                userId,
                role.roleId(),
                now
        )));
    }

    private IamTenant requireExistingTenant(Long tenantId) {
        return tenantRepository.findById(tenantId)
                .orElseThrow(() -> IamTenantManagementException.notFound(tenantId));
    }

    private IamManagedTenantUserView toUserView(IamUser user, Instant boundAt) {
        return new IamManagedTenantUserView(
                user.userId(),
                Objects.requireNonNullElse(user.username(), ""),
                Objects.requireNonNullElse(user.displayName(), ""),
                user.userType(),
                boundAt
        );
    }

    private IamManagedTenantUserCandidateView toCandidateView(IamUser user, Instant boundAt) {
        return new IamManagedTenantUserCandidateView(
                user.userId(),
                Objects.requireNonNullElse(user.username(), ""),
                Objects.requireNonNullElse(user.displayName(), ""),
                user.userType(),
                boundAt != null,
                boundAt
        );
    }

    private List<IamApp> requireActiveApps(List<Long> appIds) {
        List<IamApp> found = appRepository.findByIds(appIds);
        Map<Long, IamApp> byId = found.stream()
                .collect(Collectors.toMap(IamApp::appId, Function.identity(), (left, right) -> left, LinkedHashMap::new));
        List<IamApp> apps = new ArrayList<>();
        for (Long appId : appIds) {
            IamApp app = byId.get(appId);
            if (app == null || !APP_STATUS_ACTIVE.equals(app.status())) {
                throw IamTenantManagementException.appNotFound(appId);
            }
            apps.add(app);
        }
        return apps;
    }

    private void requireCurrentTenantStillUsable(SecurityContext context, UpdateManagedTenantCommand command) {
        if (!context.isCurrentTenant(command.tenantId())) {
            return;
        }
        if (command.status() != IamTenantStatus.ACTIVE) {
            throw IamTenantManagementException.currentTenantProtected();
        }
        if (!command.appIds().contains(context.appId())) {
            throw IamTenantManagementException.currentAppUnbind();
        }
    }

    private List<IamTenantAppGrant> replaceActiveGrants(Long tenantId, List<IamApp> apps, Instant now) {
        List<IamTenantAppGrant> grants = new ArrayList<>();
        for (IamApp app : apps) {
            grants.add(new IamTenantAppGrant(
                    nextId(),
                    tenantId,
                    app.appId(),
                    APP_STATUS_ACTIVE,
                    now,
                    null,
                    now,
                    now,
                    0L
            ));
        }
        appRepository.replaceGrants(tenantId, grants);
        return grants;
    }

    private void requireDeletable(Long tenantId) {
        if (membershipRepository.findByTenantId(tenantId).size() > 1) {
            throw IamTenantManagementException.inUse(tenantId);
        }
        List<IamOrgUnit> orgUnits = organizationRepository.findOrgUnits(tenantId);
        if (orgUnits.size() > 1 || orgUnits.stream().anyMatch(unit -> !ROOT_ORG_CODE.equals(unit.orgCode()))) {
            throw IamTenantManagementException.inUse(tenantId);
        }
        IamOrgUnit root = orgUnits.stream()
                .filter(unit -> ROOT_ORG_CODE.equals(unit.orgCode()))
                .findFirst()
                .orElse(null);
        if (root != null) {
            if (organizationRepository.findActiveMembersByOrgId(tenantId, root.orgId()).size() > 1) {
                throw IamTenantManagementException.inUse(tenantId);
            }
            if (!organizationRepository.findAllPositionsByOrgId(tenantId, root.orgId()).isEmpty()) {
                throw IamTenantManagementException.inUse(tenantId);
            }
        }
        List<IamRole> roles = accessRepository.findRoles(tenantId);
        long superAdminCount = roles.stream()
                .filter(role -> SUPER_ADMIN_ROLE_CODE.equals(role.roleCode()))
                .count();
        boolean extraRole = roles.stream().anyMatch(role -> !SUPER_ADMIN_ROLE_CODE.equals(role.roleCode()));
        if (extraRole || superAdminCount > 1) {
            throw IamTenantManagementException.inUse(tenantId);
        }
    }

    private static boolean isBuiltin(IamTenant tenant) {
        return TenantIds.DEFAULT_ADMIN_TENANT_ID.equals(tenant.tenantId());
    }

    private IamManagedTenantView toView(IamTenant tenant) {
        List<IamTenantAppGrant> grants = appRepository.findGrantsByTenantId(tenant.tenantId());
        List<Long> appIds = grants.stream().map(IamTenantAppGrant::appId).toList();
        List<IamApp> apps = appIds.isEmpty() ? List.of() : appRepository.findByIds(appIds);
        return toView(tenant, grants, apps);
    }

    private IamManagedTenantView toView(IamTenant tenant, List<IamTenantAppGrant> grants, List<IamApp> apps) {
        Map<Long, IamApp> byId = apps.stream()
                .collect(Collectors.toMap(IamApp::appId, Function.identity(), (left, right) -> left, LinkedHashMap::new));
        List<IamManagedTenantAppView> appViews = grants.stream()
                .map(grant -> {
                    IamApp app = byId.get(grant.appId());
                    return new IamManagedTenantAppView(
                            grant.appId(),
                            app == null ? null : app.appCode(),
                            app == null ? null : app.appName(),
                            grant.status()
                    );
                })
                .toList();
        return new IamManagedTenantView(
                tenant.tenantId(),
                tenant.tenantCode(),
                tenant.tenantName(),
                tenant.tenantType(),
                tenant.status(),
                tenant.isolationMode(),
                isBuiltin(tenant),
                appViews,
                tenant.createdAt(),
                tenant.updatedAt()
        );
    }

    private Long nextId() {
        return Objects.requireNonNull(idSupplier.get(), "generated id must not be null");
    }
}
