package io.saasforge.app.credential.storage;

import io.saasforge.bi.adapter.file.BiCsvStorageProof;
import io.saasforge.bi.application.common.BiPermissionCodes;
import io.saasforge.bi.application.common.BiRuntimeException;
import io.saasforge.bi.application.dashboard.PublishedDashboardQueryService;
import io.saasforge.bi.application.export.BiCsvExportService;
import io.saasforge.bi.application.export.BiExportBindingRef;
import io.saasforge.bi.domain.dashboard.BiDashboardVersion;
import io.saasforge.file.application.FileStorageOperation;
import io.saasforge.file.application.StorageWriteLifecycle;
import io.saasforge.file.domain.StorageWriteObligation.Mode;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.SQLException;
import java.time.Clock;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

import static io.saasforge.app.credential.storage.StorageExecutionAuthority.denied;

/** Revalidates the synchronous BI output against the live viewer and native publication. */
final class BiCsvStorageAuthority {
    private final Supplier<PublishedDashboardQueryService> dashboards;
    private final StorageWriteLifecycle writes;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    BiCsvStorageAuthority(Supplier<PublishedDashboardQueryService> dashboards, StorageWriteLifecycle writes, JdbcTemplate jdbc, Clock clock) {
        this.dashboards = dashboards;
        this.writes = writes;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    BiDashboardVersion requireCurrentPublication(BiCsvStorageProof proof, FileStorageOperation operation, boolean lock) {
        var output = proof.output();
        var viewer = output.viewer();
        var reference = output.binding();
        var identity = operation.identity();
        if (viewer.authMethod() != AuthenticationMethod.BEARER || viewer.sessionId() == null
                || viewer.actor().actorType() != PrincipalType.SYS_USER
                || reference.principalType() != PrincipalType.SYS_USER
                || !reference.principalId().equals(viewer.actor().actorId())
                || !reference.expiresAt().isAfter(clock.instant())
                || !viewer.tenantId().equals(identity.ownerTenantId()) || !viewer.appId().equals(identity.sourceAppId())
                || !viewer.tenantId().equals(operation.execution().tenantId())
                || !viewer.appId().equals(operation.execution().sourceAppId())
                || !proof.reference().equals(operation.execution().executionReference())
                || operation.action() != FileStorageOperation.Action.WRITE || identity.mode() != Mode.DIRECT
                || !BiCsvStorageProof.PURPOSE.equals(operation.internalPurpose())
                || !BiCsvExportService.BIZ_TYPE.equals(identity.bizType()) || !BiCsvExportService.BIZ_ROLE.equals(identity.bizRole())
                || !reference.encode().equals(identity.bizId()) || !proof.reference().equals(identity.idempotencyKey())
                || !"text/csv".equals(identity.contentType()) || output.sizeBytes() != identity.sizeBytes()
                || !output.checksumSha256().equals(identity.checksumSha256())) throw denied();
        if (lock) lockViewerRows(viewer);
        try {
            var publication = dashboards().requireCsvPublication(viewer, output.dashboardCode(), reference.dashboardVersionId(),
                    output.revision(), output.widgetKey(), lock);
            if (lock) {
                lockPermissionRows(viewer, publication.viewPermissionCode());
                // The dashboard parent remains locked through File's committed wire-start claim.
                if (writes.findOpenSystemDirectReferences(identity, reference.encodedOwnerPrefix(), BiCsvStorageProof.REFERENCE_PREFIX)
                        .stream().anyMatch(candidate -> sameOwner(candidate, reference))) throw denied();
            }
            return publication;
        } catch (BiRuntimeException invalidPublication) {
            throw denied();
        }
    }

    void requireCurrentViewer(BiCsvStorageProof proof, SecurityContext current, BiDashboardVersion publication) {
        var accepted = proof.output().viewer();
        if (!current.appCode().equals(accepted.appCode()) || !current.hasPermission(BiPermissionCodes.DASHBOARD_EXPORT)
                || current.isSuperAdmin() != accepted.isSuperAdmin()
                || !current.permissionCodes().containsAll(accepted.permissionCodes())
                || !Set.copyOf(current.dataScopes()).equals(Set.copyOf(accepted.dataScopes()))
                || !Objects.equals(current.primaryOrgId(), accepted.primaryOrgId())
                || !current.orgIds().equals(accepted.orgIds()) || !current.positionIds().equals(accepted.positionIds())) throw denied();
        try {
            dashboards().requireCsvViewer(current, publication);
        } catch (BiRuntimeException invalidViewer) {
            throw denied();
        }
    }

    private PublishedDashboardQueryService dashboards() {
        var service = dashboards.get();
        if (service == null) throw denied();
        return service;
    }

    private void lockViewerRows(SecurityContext viewer) {
        Long tenant = viewer.tenantId();
        Long principal = viewer.actor().actorId();
        requireRow("select id from auth_refresh_session where id=? and tenant_id=? and app_id=? for share",
                viewer.sessionId(), tenant, viewer.appId());
        // Employee deactivation updates the tenant membership before the global user.
        requireRow("select id from sys_user_tenant where tenant_id=? and user_id=? and status='ACTIVE' for share", tenant, principal);
        requireRow("select id from sys_user where id=? and status='ACTIVE' for share", principal);
        // Organization writers can update member rows before the membership or in primary-first order.
        try {
            jdbc.queryForList("select id from sys_org_member where tenant_id=? and user_id=? order by id for share nowait",
                    Long.class, tenant, principal);
        } catch (DataAccessException failure) {
            if (failure.getMostSpecificCause() instanceof SQLException sql && "55P03".equals(sql.getSQLState())) throw denied();
            throw failure;
        }
        // Role permission/scope changes and individual role removal take the Role before its grants.
        var roles = jdbc.queryForList("""
                select r.id from sys_role r join sys_user_role u on u.tenant_id=r.tenant_id and u.role_id=r.id
                where u.tenant_id=? and u.user_id=? order by r.id for share of r
                """, Long.class, tenant, principal);
        var memberships = jdbc.queryForList("""
                select role_id from sys_user_role where tenant_id=? and user_id=? order by role_id for share
                """, Long.class, tenant, principal);
        if (!roles.equals(memberships)) throw denied();
        jdbc.queryForList("""
                select s.id from sys_data_scope s where s.tenant_id=? and exists(
                    select 1 from sys_role_data_scope g join sys_user_role u on u.tenant_id=g.tenant_id and u.role_id=g.role_id
                    where g.tenant_id=s.tenant_id and g.data_scope_id=s.id and u.user_id=?)
                order by s.id for share of s
                """, Long.class, tenant, principal);
    }

    private void lockPermissionRows(SecurityContext viewer, String dashboardPermission) {
        jdbc.queryForList("""
                select p.id from sys_permission p where
                  (p.metadata_scope='GLOBAL' or (p.metadata_scope='APP' and p.app_id=?)
                    or (p.metadata_scope='TENANT' and p.app_id=? and p.tenant_id=?))
                  and (p.permission_code in (?,?,?) or exists(
                    select 1 from sys_role_permission g join sys_user_role u on u.tenant_id=g.tenant_id and u.role_id=g.role_id
                    where g.tenant_id=? and u.user_id=? and g.permission_id=p.id))
                order by p.id for share of p
                """, Long.class, viewer.appId(), viewer.appId(), viewer.tenantId(), BiPermissionCodes.DASHBOARD_VIEW,
                BiPermissionCodes.DASHBOARD_EXPORT, dashboardPermission, viewer.tenantId(), viewer.actor().actorId());
    }

    private void requireRow(String sql, Object... coordinates) {
        if (jdbc.queryForList(sql, Long.class, coordinates).size() != 1) throw denied();
    }

    private static boolean sameOwner(String encoded, BiExportBindingRef current) {
        try {
            var previous = BiExportBindingRef.decode(encoded);
            return encoded.equals(previous.encode()) && previous.dashboardVersionId().equals(current.dashboardVersionId())
                    && previous.principalType() == current.principalType() && previous.principalId().equals(current.principalId());
        } catch (IllegalArgumentException malformed) {
            return false;
        }
    }
}
