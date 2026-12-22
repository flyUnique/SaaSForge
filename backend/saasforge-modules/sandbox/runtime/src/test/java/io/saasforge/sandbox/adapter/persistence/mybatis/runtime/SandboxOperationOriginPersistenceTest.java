package io.saasforge.sandbox.adapter.persistence.mybatis.runtime;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import io.saasforge.sandbox.core.runtime.SandboxOperation;
import io.saasforge.sandbox.core.runtime.SandboxOperationOrigin;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class SandboxOperationOriginPersistenceTest {
    @Test
    void originRoundTripsForTwoAppsAndHistoricalAbsenceRemainsUnknown() {
        var converter = new SandboxOperationEntityConverter();
        for (long appId : new long[]{21L, 22L}) {
            var operation = SandboxOperation.pending(appId, new SandboxRuntimeScope(10L, appId), 7001L,
                    SandboxOperationType.SANDBOX_KILL, "sha256:" + "a".repeat(64), "stop", Instant.now());
            assertThat(converter.toAggregate(converter.toEntity(operation)).origin()).isNull();
            var origin = new SandboxOperationOrigin("SYSTEM", null, "run-" + appId, "cleanup");
            operation.recordOrigin(origin);
            var restored = converter.toAggregate(converter.toEntity(operation));
            assertThat(restored.origin()).isEqualTo(origin);
            assertThat(restored.scope()).isEqualTo(operation.scope());
        }
    }

    @Test
    void compareAndSetSqlCannotOverwriteOriginButInsertIncludesIt() {
        var table = TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(),
                "origin-test"), SandboxOperationEntity.class);
        assertThat(table.getAllSqlSet(false, "et.")).doesNotContain(
                "requested_by_type", "requested_by_id", "request_execution_reference", "request_reason");
        assertThat(table.getAllInsertSqlColumnMaybeIf(null)).contains(
                "requested_by_type", "requested_by_id", "request_execution_reference", "request_reason");
    }
}
