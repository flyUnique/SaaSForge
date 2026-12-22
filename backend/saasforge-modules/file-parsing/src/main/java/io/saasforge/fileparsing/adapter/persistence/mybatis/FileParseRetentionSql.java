package io.saasforge.fileparsing.adapter.persistence.mybatis;

/** Retention uses the exact immutable profile version accepted with the request. */
final class FileParseRetentionSql {

    static final String ARTIFACT_ELIGIBLE = """
            AND request.terminal_at &lt;= #{cutoff}
            AND request.status IN ('ACCEPTED', 'PARTIALLY_ACCEPTED', 'REJECTED', 'CANCELLED', 'FAILED')
            AND NOT EXISTS (
                SELECT 1 FROM file_parse_debug_source_pin debug_pin
                WHERE debug_pin.tenant_id = request.tenant_id
                  AND debug_pin.source_app_id = request.source_app_id
                  AND debug_pin.source_request_id = request.id
                  AND debug_pin.unbound_at IS NULL
            )
            AND NOT EXISTS (
                SELECT 1 FROM file_parse_flow_run retained_flow
                WHERE retained_flow.tenant_id = request.tenant_id
                  AND retained_flow.source_app_id = request.source_app_id
                  AND retained_flow.production_request_id = request.id
            )
            AND EXISTS (
                SELECT 1 FROM file_parse_profile_version retention_version
                WHERE retention_version.id = request.profile_version_id
                  AND retention_version.profile_id = request.profile_id
                  AND retention_version.app_id = request.source_app_id
                  AND retention_version.status IN ('PUBLISHED', 'RETIRED')
                  AND retention_version.published_at IS NOT NULL
                  AND request.terminal_at + (retention_version.retention_policy -&gt;&gt; 'intermediateDays')::integer
                      * INTERVAL '24 hours' &lt;= #{cutoff}
            )
            """;

    private FileParseRetentionSql() {
    }
}
