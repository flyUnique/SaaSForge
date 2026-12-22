package io.saasforge.agent.adapter.persistence.mybatis;

import io.saasforge.agent.adapter.persistence.mybatis.metadata.AgentDefinitionMapper;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.AgentMcpConnectionMapper;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.AgentMcpDiscoverySnapshotMapper;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.AgentMcpEntityConverter;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.AgentMetadataEntityConverter;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.AgentSkillDefinitionMapper;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.AgentSkillEntityConverter;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.MybatisAgentDefinitionRepository;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.MybatisAgentMcpConnectionRepository;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.MybatisAgentSkillDefinitionRepository;
import io.saasforge.agent.adapter.persistence.mybatis.runtime.AgentMessageMapper;
import io.saasforge.agent.adapter.persistence.mybatis.runtime.AgentRunEventMapper;
import io.saasforge.agent.adapter.persistence.mybatis.runtime.AgentRuntimeEntityConverter;
import io.saasforge.agent.adapter.persistence.mybatis.runtime.MybatisAgentMessageRepository;
import io.saasforge.agent.adapter.persistence.mybatis.runtime.MybatisAgentRunEventRepository;
import io.saasforge.agent.core.scope.AgentMetadataLookup;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.session.AgentSessionKey;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Instant;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class AgentCursorFetchLimitTest {
    @ParameterizedTest
    @CsvSource({"22, 21, 21", "23, 501, 501", "22, 502, 501"})
    void passesOnlyOneExtraRowToTheScopedMetadataMappers(Long appId, int requested, int fetched) {
        var owner = MetadataOwner.tenant(appId, 11L);
        var lookup = AgentMetadataLookup.forOwner(owner);
        var definitions = mock(AgentDefinitionMapper.class);
        var skills = mock(AgentSkillDefinitionMapper.class);
        var connections = mock(AgentMcpConnectionMapper.class);
        new MybatisAgentDefinitionRepository(definitions, mock(AgentMetadataEntityConverter.class))
                .listVisible(lookup, 7L, requested);
        var skillRepository = new MybatisAgentSkillDefinitionRepository(skills, mock(AgentSkillEntityConverter.class));
        skillRepository.listVisible(lookup, 7L, requested);
        skillRepository.catalog(lookup, 7L, requested, "search", List.of(3L));
        new MybatisAgentMcpConnectionRepository(connections, mock(AgentMcpDiscoverySnapshotMapper.class),
                mock(AgentMcpEntityConverter.class)).list(owner, 7L, requested);
        verify(definitions).selectVisiblePage(appId, 11L, 7L, fetched);
        verify(skills).selectVisiblePage(appId, 11L, 7L, fetched);
        verify(skills).selectCatalog(appId, 11L, 7L, fetched, "search", List.of(3L));
        verify(connections).selectPageScoped(appId, 11L, 7L, fetched);
    }

    @ParameterizedTest
    @CsvSource({"22, 21, 21", "23, 501, 501", "22, 502, 501"})
    void retainsTheExtraEventAndMessageWithinTheExactRunScope(Long appId, int requested, int fetched) {
        var scope = new AgentRuntimeScope(11L, appId);
        var messages = mock(AgentMessageMapper.class);
        var events = mock(AgentRunEventMapper.class);
        var converter = mock(AgentRuntimeEntityConverter.class);
        var messageRepository = new MybatisAgentMessageRepository(messages, converter);
        messageRepository.findRecentSummariesBefore(scope, 10L, 17L, requested);
        new MybatisAgentRunEventRepository(events, converter).listAfter(scope, 34L, 9L, requested);
        verify(messages).selectRecentSummaries(11L, appId, 10L, 17L, fetched);
        verify(events).selectAfter(11L, appId, 34L, 9L, fetched);
    }

    @Test
    void emptyBatchesAvoidQueriesAndInvalidBatchesAreRejectedWithoutTruncation() {
        var scope = new AgentRuntimeScope(11L, 22L);
        var key = new AgentSessionKey(scope, PrincipalType.SYS_USER, 41L, 10L, 7L);
        var mapper = mock(AgentMessageMapper.class);
        var repository = new MybatisAgentMessageRepository(mapper, mock(AgentRuntimeEntityConverter.class));
        assertThat(repository.findInputSources(key, List.of())).isEmpty();
        assertThat(repository.findAvailableContents(scope, 10L, List.of(), Instant.EPOCH, true)).isEmpty();
        assertThatThrownBy(() -> repository.findInputSources(key,
                Collections.nCopies(AgentContracts.MAX_SESSION_SOURCES + 1, 41L)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> repository.findAvailableContents(scope, 10L,
                Collections.nCopies(AgentContracts.MAX_CURSOR_FETCH_SIZE + 1, 41L), Instant.EPOCH, true))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> repository.findInputSources(key, List.of(41L, 0L)))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(mapper);
    }
}
