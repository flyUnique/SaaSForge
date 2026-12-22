package io.saasforge.agent.adapter.persistence.mybatis.metadata;

import io.saasforge.agent.core.definition.AgentDefinition;
import io.saasforge.agent.core.definition.AgentDefinitionCodeConflictException;
import io.saasforge.metadata.MetadataOwner;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DuplicateKeyException;

import java.sql.SQLException;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MybatisAgentDefinitionCodeConflictTest {
    @ParameterizedTest
    @ValueSource(strings = {"uk_agent_definition_app_shared_code", "uk_agent_definition_app_tenant_code"})
    void translatesOnlyTheNativeOwnerCodeUniqueConstraints(String constraint) {
        var mapper = mock(AgentDefinitionMapper.class);
        var converter = mock(AgentMetadataEntityConverter.class);
        when(converter.toDefinitionEntity(any())).thenReturn(new AgentDefinitionEntity());
        doThrow(new DuplicateKeyException("insert failed", new SQLException(
                "duplicate key violates unique constraint \"" + constraint + "\"", "23505")))
                .when(mapper).insert(any(AgentDefinitionEntity.class));

        assertThatThrownBy(() -> new MybatisAgentDefinitionRepository(mapper, converter).insert(definition()))
                .isInstanceOf(AgentDefinitionCodeConflictException.class);
    }

    @Test
    void leavesUnrelatedPersistenceFailuresUnchanged() {
        var mapper = mock(AgentDefinitionMapper.class);
        var converter = mock(AgentMetadataEntityConverter.class);
        when(converter.toDefinitionEntity(any())).thenReturn(new AgentDefinitionEntity());
        var failure = new DuplicateKeyException("duplicate primary key agent_definition_pkey");
        doThrow(failure).when(mapper).insert(any(AgentDefinitionEntity.class));

        assertThatThrownBy(() -> new MybatisAgentDefinitionRepository(mapper, converter).insert(definition()))
                .isSameAs(failure);
    }

    private static AgentDefinition definition() {
        return AgentDefinition.create(101L, MetadataOwner.tenant(22L, 11L), "support", "Support", null,
                7L, Instant.parse("2026-09-17T09:00:00Z"));
    }
}
