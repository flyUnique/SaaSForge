package io.saasforge.app.metadatarelease.query;

import io.saasforge.bi.application.common.BiAccessPolicy;
import io.saasforge.bi.application.common.BiPermissionCodes;
import io.saasforge.dataexchange.application.common.ExchangePermissionCodes;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.reporting.application.common.ReportAccessPolicy;
import io.saasforge.reporting.application.common.ReportingPermissionCodes;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.AuthorizationPort;
import io.saasforge.security.AuthorizationRequest;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import javax.sql.DataSource;
import java.util.List;
import java.util.Objects;

/** App-level, read-only projection. Installation history and effective route are independent facts. */
public final class InstalledResourceQueryService {
    private final NamedParameterJdbcTemplate jdbc;
    private final String environmentCode;
    private final AuthorizationPort authorization;

    public InstalledResourceQueryService(DataSource source, String environmentCode, AuthorizationPort authorization) {
        this.jdbc = new NamedParameterJdbcTemplate(Objects.requireNonNull(source, "source"));
        this.environmentCode = Objects.requireNonNull(environmentCode, "environmentCode");
        this.authorization = authorization;
    }

    public List<Status> find(SecurityContext context, String resourceType, List<Long> resourceIds) {
        ResourceType type;
        try {
            type = ResourceType.valueOf(resourceType);
        } catch (IllegalArgumentException | NullPointerException exception) {
            throw invalidRequest();
        }
        requireRead(context, type);
        if (resourceIds == null || resourceIds.size() > 100
                || resourceIds.stream().anyMatch(id -> id == null || id <= 0)) {
            throw invalidRequest();
        }
        if (resourceIds.isEmpty()) return List.of();
        String routeFields=type == ResourceType.REPORT_VERSION ? "pr.policy_json is not null as managed, case when pr.policy_json is null then null when p.paused then 'PAUSED' else 'ACTIVE' end as route_status" : "false as managed, null::varchar as route_status";
        String routeJoins=type == ResourceType.REPORT_VERSION ? """
                left join metadata_version_route_policy p on p.metadata_scope='APP' and p.app_id=r.app_id
                    and p.resource_type=:resourceType and p.resource_key=r.code and p.environment_code=:environmentCode
                left join metadata_version_route_revision pr on pr.policy_id=p.id and pr.revision=p.active_revision
                """ : "";
        String visibility = type == ResourceType.EXCHANGE_QUERY_VERSION ? QUERY_VISIBILITY : "";
        String sql = """
                select distinct on (r.id) r.id as resource_id, i.id as installation_id,
                    i.state as installation_state, %s, application.id as application_id,
                    case when application.id is null then null
                        when r.current_published_version_id is not distinct from application.after_published_version_id
                            and r.enabled = application.after_enabled
                        then case when application.operation = 'APPLY' then 'APPLIED' else 'REVERTED' end
                        else 'LOCAL_CHANGED' end as application_status
                from %s r
                join metadata_release_resource_mapping m on m.app_id = r.app_id
                    and m.local_resource_id = r.id and m.resource_type = :resourceType
                join metadata_release_step step on step.app_id = m.app_id and step.mapping_id = m.id
                    and step.resource_type = m.resource_type and step.state = 'SUCCEEDED'
                join metadata_release_installation i on i.app_id = step.app_id and i.id = step.installation_id
                %s
                left join lateral (
                    select a.id, a.operation,
                        cast(cast(item.after_head_json ->> 'stateJson' as jsonb) ->> 'currentPublishedVersionId' as bigint) as after_published_version_id,
                        cast(cast(item.after_head_json ->> 'stateJson' as jsonb) ->> 'enabled' as boolean) as after_enabled
                    from metadata_release_application_item item
                    join metadata_release_application a on a.app_id = item.app_id and a.id = item.application_id
                    where item.app_id = r.app_id and item.resource_id = r.id and item.resource_type = :resourceType
                    order by a.applied_at desc, a.id desc limit 1
                ) application on true
                where r.app_id = :appId and r.id in (:resourceIds) %s
                order by r.id, i.created_at desc, i.id desc, m.installed_at desc, m.id desc
                """.formatted(routeFields, type.table, routeJoins, visibility);
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("appId", context.appId())
                .addValue("tenantId", context.tenantId())
                .addValue("resourceIds", resourceIds.stream().distinct().toList())
                .addValue("resourceType", resourceType)
                .addValue("environmentCode", environmentCode)
                .addValue("includeUnpublished", type == ResourceType.EXCHANGE_QUERY_VERSION
                        && context.hasPermission(ExchangePermissionCodes.QUERY_APPROVE)
                        && queryAuthorized(context, ExchangePermissionCodes.QUERY_APPROVE));
        return jdbc.query(sql, parameters, (row, index) -> new Status(
                row.getString("resource_id"), row.getString("installation_id"), row.getString("installation_state"),
                row.getBoolean("managed"), row.getString("route_status"),
                row.getString("application_status"), row.getString("application_id")));
    }

    private void requireRead(SecurityContext context, ResourceType type) {
        if (context == null || context.authMethod() != AuthenticationMethod.BEARER
                || context.actor().actorType() != PrincipalType.SYS_USER
                || context.actor().actorId() == null || context.actor().actorId() <= 0
                || context.appId() == null || context.appId() <= 0
                || context.tenantId() == null || context.tenantId() <= 0
                || context.sessionId() == null || context.sessionId() <= 0) {
            throw forbidden();
        }
        switch (type) {
            case REPORT_VERSION -> new ReportAccessPolicy().requireDefinitionManagement(
                    context, ReportingPermissionCodes.DEFINITION_READ);
            case BI_DATASET_VERSION -> new BiAccessPolicy().requireControlPlane(context, BiPermissionCodes.DATASET_READ);
            case EXCHANGE_QUERY_VERSION -> {
                if (!context.hasPermission(ExchangePermissionCodes.QUERY_READ)
                        || !queryAuthorized(context, ExchangePermissionCodes.QUERY_READ)) throw forbidden();
            }
        }
    }

    private boolean queryAuthorized(SecurityContext context, String permission) {
        return authorization != null && authorization.authorize(context,
                new AuthorizationRequest(permission, "data-exchange:query", DataScopeType.ALL, context.tenantId()))
                .isAllowed();
    }

    private static ApplicationException invalidRequest() {
        return new ApplicationException(ErrorType.BAD_REQUEST, "INSTALLED_RESOURCE_INVALID_REQUEST",
                "资源类型无效或资源 ID 超出批量限制");
    }

    private static ApplicationException forbidden() {
        return new ApplicationException(ErrorType.FORBIDDEN, "INSTALLED_RESOURCE_FORBIDDEN", "无权读取资源安装状态");
    }

    public record Status(String resourceId, String installationId, String installationState,
                         boolean managed, String routeStatus,
                         String applicationStatus, String applicationId) {

    }

    private enum ResourceType {
        REPORT_VERSION("report_definition"), BI_DATASET_VERSION("bi_dataset"), EXCHANGE_QUERY_VERSION("exchange_query");
        private final String table;
        ResourceType(String table) { this.table = table; }
    }

    // Matches Query management/list visibility, including tenant shadows and published data-source grants.
    private static final String QUERY_VISIBILITY = """
            and ((r.metadata_scope = 'TENANT' and r.tenant_id = :tenantId)
                or (r.metadata_scope = 'APP' and (:includeUnpublished = true or (
                    not exists (select 1 from exchange_query tenant_q
                        where tenant_q.app_id = r.app_id and tenant_q.metadata_scope = 'TENANT'
                            and tenant_q.tenant_id = :tenantId and tenant_q.query_code = r.query_code)
                    and exists (select 1 from exchange_query_version qv
                        join exchange_data_source_version dsv on dsv.id = qv.data_source_version_id
                        join exchange_data_source ds on ds.id = dsv.data_source_id
                            and ds.app_id = r.app_id and ds.metadata_scope = 'APP'
                        join exchange_data_source_tenant_grant grant_row on grant_row.data_source_id = ds.id
                        where qv.id = r.current_published_version_id and grant_row.tenant_id = :tenantId)
                ))))
            """;
}
