package io.saasforge.sandbox.adapter.persistence.mybatis.runtime;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class SandboxManagementPagingRepositoryTest {
    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void operationAndProcessCursorsKeepBothTrustedScopesInSql() {
        SandboxOperationMapper operations = mock(SandboxOperationMapper.class);
        SandboxProcessMapper processes = mock(SandboxProcessMapper.class);
        var operationRepository = new MybatisSandboxOperationRepository(operations, new SandboxOperationEntityConverter());
        var processRepository = new MybatisSandboxProcessRepository(processes, new SandboxProcessEntityConverter());
        for (Long appId : java.util.List.of(21L, 22L)) {
            var scope = new SandboxRuntimeScope(10L, appId);
            operationRepository.findPageBySandboxId(scope, 101L, 301L, 21);
            processRepository.findPageBySandboxId(scope, 101L, 201L, 21);
            var operationQuery = ArgumentCaptor.forClass(QueryWrapper.class);
            var processQuery = ArgumentCaptor.forClass(QueryWrapper.class);
            verify(operations).selectList(operationQuery.capture());
            verify(processes).selectList(processQuery.capture());
            for (QueryWrapper query : java.util.List.of(operationQuery.getValue(), processQuery.getValue())) {
                assertThat(query.getSqlSegment()).contains("tenant_id", "source_app_id", "sandbox_id", "id <", "ORDER BY id DESC", "limit 21");
                assertThat(query.getParamNameValuePairs().values()).contains(10L, appId, 101L);
            }
            clearInvocations(operations, processes);
        }
    }
}
