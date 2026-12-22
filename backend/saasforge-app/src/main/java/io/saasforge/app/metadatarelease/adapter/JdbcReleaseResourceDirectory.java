package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.app.metadatarelease.query.ReleaseResourceCatalogService.Directory;
import io.saasforge.app.metadatarelease.query.ReleaseResourceCatalogService.NativeResource;
import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;

/** Read-only native identities. SQL identifiers are trusted registrations, never client input. */
public final class JdbcReleaseResourceDirectory implements Directory {
    private record Source(String table, String code, String name, String historyKey, Owner owner) { }
    private enum Owner { APP, TENANT, EXCHANGE, GLOBAL }
    private static final Map<String, Source> SOURCES = Map.ofEntries(
            source("REPORT_VERSION", "report_definition", "code", "name", "code", Owner.APP),
            source("BI_DATASET_VERSION", "bi_dataset", "dataset_code", "dataset_name", "id::text", Owner.APP),
            source("BI_DIMENSION", "bi_dimension", "dimension_code", "dimension_name", "id::text", Owner.APP),
            source("BI_METRIC_VERSION", "bi_metric", "metric_code", "metric_name", "id::text", Owner.APP),
            source("BI_CHART", "bi_chart", "chart_code", "chart_name", "id::text", Owner.APP),
            source("BI_DASHBOARD", "bi_dashboard", "dashboard_code", "dashboard_name", "id::text", Owner.APP),
            source("EXCHANGE_DATA_SOURCE", "exchange_data_source", "data_source_code", "data_source_code", "id::text", Owner.EXCHANGE),
            source("EXCHANGE_QUERY_VERSION", "exchange_query", "query_code", "query_code", "id::text", Owner.EXCHANGE),
            source("EXCHANGE_TEMPLATE", "exchange_template", "template_code", "template_code", "id::text", Owner.EXCHANGE),
            source("CACHE_POLICY", "cache_policy", "scene_code", "scene_code", "scene_code", Owner.GLOBAL),
            source("MESSAGE_EVENT_RULE", "message_event_rule", "rule_code", "rule_name", "id::text", Owner.TENANT),
            source("MESSAGE_TEMPLATE", "message_template", "template_code", "template_name", "template_code", Owner.TENANT),
            source("WORKFLOW_TEMPLATE", "workflow_template", "flow_code", "flow_name", "flow_code", Owner.TENANT),
            source("FILE_PARSE_PROFILE", "file_parse_profile", "profile_code", "display_name", "profile_code", Owner.APP),
            source("DOCUMENT_TEMPLATE", "document_template", "template_code", "template_name", "id::text", Owner.APP),
            source("CONTRACT_TEMPLATE", "contract_template", "template_code", "template_name", "id::text", Owner.APP),
            source("IAM_INITIALIZATION_TEMPLATE", "sys_tenant_app_initialization_template", "template_code", "template_name", "id::text", Owner.APP),
            source("AI_PROMPT", "ai_prompt_template", "use_case_code", "use_case_code", "use_case_code", Owner.TENANT),
            source("AGENT_RELEASE", "agent_definition", "agent_code", "agent_name", "id::text", Owner.TENANT),
            source("AGENT_SKILL_RELEASE", "agent_skill_definition", "skill_code", "skill_name", "id::text", Owner.TENANT),
            source("AGENT_CAPABILITY", "agent_capability", "capability_code", "capability_name", "capability_code", Owner.TENANT),
            source("AGENT_POLICY", "(select p.*, case when p.policy_scope in ('APP','TENANT') then p.policy_code "
                    + "when p.policy_scope='AGENT_RELEASE' then p.policy_code || ':AGENT_RELEASE:' || case when r.tenant_id is null then 'APP' else 'TENANT' end || ':' || d.agent_code || ':' || r.release_no::text "
                    + "when p.policy_scope='CAPABILITY' then p.policy_code || ':CAPABILITY:' || case when c.tenant_id is null then 'APP' else 'TENANT' end || ':' || cap.capability_code || ':' || c.capability_version::text end as source_code "
                    + "from agent_policy p left join agent_release r on p.policy_scope='AGENT_RELEASE' and r.id=p.scope_ref_id and r.app_id=p.app_id "
                    + "left join agent_definition d on d.id=r.definition_id and d.app_id=r.app_id "
                    + "left join agent_capability_version c on p.policy_scope='CAPABILITY' and c.id=p.scope_ref_id and c.app_id=p.app_id "
                    + "left join agent_capability cap on cap.id=c.capability_id and cap.app_id=c.app_id) policy_sources", "source_code", "source_code",
                    "policy_scope || ':' || case when scope_ref_id is null then '' else scope_ref_id::text || ':' end || policy_code", Owner.TENANT),
            source("SANDBOX_TEMPLATE", "sandbox_template", "code", "code", "code", Owner.GLOBAL),
            source("SANDBOX_PROFILE", "sandbox_profile", "code", "code", "code", Owner.GLOBAL),
            source("SANDBOX_PROVIDER_ROUTE", "sandbox_provider_route", "code", "code", "code", Owner.GLOBAL));
    private final JdbcTemplate jdbc;
    public JdbcReleaseResourceDirectory(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override public String probeKey(String type, MetadataScope scope) {
        Source source = required(type);
        if (type.equals("AGENT_POLICY")) return scope.name() + ":catalog";
        return source.historyKey().equals("id::text") ? "1" : "catalog";
    }

    @Override public PageResult<NativeResource> list(ReleaseAccess access, String type, MetadataScope scope, String keyword, PageRequest page) {
        Source source = required(type);
        var args = new ArrayList<Object>();
        String query = identities(source, access, scope, args);
        if (keyword != null && !keyword.isBlank()) {
            if (keyword.length() > 200) throw new IllegalArgumentException("RELEASE_RESOURCE_KEYWORD_INVALID");
            query += " and (strpos(lower(" + source.code() + "),lower(?))>0 or strpos(lower(" + source.name() + "),lower(?))>0)";
            args.add(keyword); args.add(keyword);
        }
        String directory = "select distinct on (" + source.historyKey() + ") id::text as id," + source.code()
                + " as code," + source.name() + " as label," + source.historyKey() + " as history_key " + query
                + " order by " + source.historyKey() + ",id desc";
        long count = jdbc.queryForObject("select count(*) from (" + directory + ") resources", Long.class, args.toArray());
        args.add(page.pageSize()); args.add(page.offset());
        var rows = jdbc.query("select * from (" + directory + ") resources order by code,history_key limit ? offset ?",
                (rs, index) -> new NativeResource(rs.getString("id"), rs.getString("code"), rs.getString("label"), rs.getString("history_key")), args.toArray());
        return PageResult.of(rows, count, page);
    }

    @Override public NativeResource find(ReleaseAccess access, String type, MetadataScope scope, String code) {
        Source source = required(type);
        var args = new ArrayList<Object>();
        String query = identities(source, access, scope, args) + " and " + source.code() + "=?";
        args.add(code);
        var rows = jdbc.query("select distinct on (" + source.historyKey() + ") id::text as id," + source.code()
                + " as code," + source.name() + " as label," + source.historyKey() + " as history_key " + query
                + " order by " + source.historyKey() + ",id desc limit 2",
                (rs, index) -> new NativeResource(rs.getString("id"), rs.getString("code"), rs.getString("label"), rs.getString("history_key")), args.toArray());
        if (rows.size() != 1) throw new IllegalArgumentException("RELEASE_RESOURCE_NOT_FOUND_OR_AMBIGUOUS");
        return rows.getFirst();
    }

    private String identities(Source source, ReleaseAccess access, MetadataScope scope, List<Object> args) {
        String filter;
        if (scope == MetadataScope.GLOBAL) {
            if (source.owner() != Owner.GLOBAL) throw new IllegalArgumentException("RELEASE_TYPE_SCOPE_UNSUPPORTED");
            filter = "app_id is null and metadata_scope='GLOBAL'";
        } else {
            args.add(access.appId());
            filter = "app_id=?";
            if (source.owner() == Owner.GLOBAL) filter += " and metadata_scope='APP'";
            if (source.owner() == Owner.TENANT || source.owner() == Owner.EXCHANGE) {
                if (scope == MetadataScope.TENANT) { filter += " and tenant_id=?"; args.add(access.operationTenantId()); }
                else filter += " and tenant_id is null";
            } else if (scope != MetadataScope.APP) throw new IllegalArgumentException("RELEASE_TYPE_SCOPE_UNSUPPORTED");
            if (source.owner() == Owner.EXCHANGE) filter += scope == MetadataScope.TENANT ? " and metadata_scope='TENANT'" : " and metadata_scope='APP'";
        }
        return "from " + source.table() + " where " + filter;
    }
    private static Map.Entry<String, Source> source(String type, String table, String code, String name, String key, Owner owner) {
        return Map.entry(type, new Source(table, code, name, key, owner));
    }
    private static Source required(String type) {
        Source source = SOURCES.get(type);
        if (source == null) throw new IllegalArgumentException("UNSUPPORTED_DEPENDENCY_TYPE");
        return source;
    }
}
