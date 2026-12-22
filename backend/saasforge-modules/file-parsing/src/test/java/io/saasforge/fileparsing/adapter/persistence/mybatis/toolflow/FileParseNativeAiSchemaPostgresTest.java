package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class FileParseNativeAiSchemaPostgresTest extends FileParseFlowPostgresSupport {
    @Test void actualAiLedgerHasAnOwnedRawReturnIndependentOfLocalDecodingAndOldUnknownAttempts() {
        assertThat(jdbc.queryForList("select column_name from information_schema.columns where table_schema='public' and table_name='ai_invocation'",String.class))
                .contains("native_call_identity","native_call_snapshot","native_call_digest","native_state","native_producer_token",
                        "native_requested_by_type","native_requested_by_id","native_returned_payload","native_returned_digest","native_returned_at",
                        "native_unknown_at","native_unknown_code","native_failure_retryable");
    }
}
