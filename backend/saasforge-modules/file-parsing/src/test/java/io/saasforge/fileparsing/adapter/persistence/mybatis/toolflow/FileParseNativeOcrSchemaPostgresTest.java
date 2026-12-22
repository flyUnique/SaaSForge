package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseNativeOcrSchemaPostgresTest extends FileParseFlowPostgresSupport {
    @Test void theOwnedOcrLedgerSeparatesCallerOriginRawReturnAndUncertainty() {
        assertThat(jdbc.queryForList("select column_name from information_schema.columns where table_schema='public' and table_name='ocr_recognition'",String.class))
                .contains("native_call_identity","native_call_snapshot","native_call_digest","native_state","native_producer_token",
                        "native_requested_by_type","native_requested_by_id","native_result_digest","native_quality_snapshot",
                        "native_unknown_at","native_unknown_code","native_failure_retryable");
    }
    @Test void anInitiatingUserCannotBeRecordedWithoutItsRegisteredIdentity() {
        assertThatThrownBy(() -> jdbc.update("""
                insert into ocr_recognition(id,tenant_id,source_app_id,file_code,recognition_type,provider_code,idempotency_key,created_at,updated_at,
                    native_call_identity,native_call_snapshot,native_call_digest,native_state,native_producer_token,native_requested_by_type,native_requested_by_id)
                values (?,7,10,'controlled','GENERAL_TEXT','local',?,?,?,?,'{}',?,'RESERVED','token','SYS_USER',null)
                """,IDS.incrementAndGet(),"native-actor-test",at(NOW),at(NOW),"native:actor",HASH))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }
}
