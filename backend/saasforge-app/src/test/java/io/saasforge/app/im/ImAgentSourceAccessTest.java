package io.saasforge.app.im;

import io.saasforge.agent.application.runtime.AgentRuntimePolicyException;
import io.saasforge.agent.application.security.AgentRunIdentitySnapshotFactory;
import io.saasforge.agent.core.run.AgentRun;
import io.saasforge.agent.core.run.AgentRunResult;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.session.AgentSessionKey;
import io.saasforge.agent.port.context.AgentOutputReferencePort;
import io.saasforge.agent.port.context.AgentSessionSourcePolicy;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.agent.port.runtime.AgentRunResultRepository;
import io.saasforge.app.im.agent.ImAgentSourceAccess;
import io.saasforge.app.im.security.ImApplicationPolicy;
import io.saasforge.app.im.web.ImUiQueries;
import io.saasforge.im.application.ImAccess;
import io.saasforge.im.application.ImMessageService;
import io.saasforge.im.core.ImActor;
import io.saasforge.im.core.ImContent;
import io.saasforge.im.core.ImDispatch;
import io.saasforge.im.core.ImException;
import io.saasforge.im.core.ImMessageKind;
import io.saasforge.im.core.ImScope;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ImAgentSourceAccessTest {
    private final SecurityContext context = ImIdentityAdapterTest.context(101L, 201L, 301L, 401L);
    private final AgentRuntimeScope scope = new AgentRuntimeScope(101L, 201L);
    private final AgentRunRepository runs = mock(AgentRunRepository.class);
    private final AgentRunResultRepository results = mock(AgentRunResultRepository.class);
    private final AgentSessionSourcePolicy sources = mock(AgentSessionSourcePolicy.class);
    private final AgentOutputReferencePort references = mock(AgentOutputReferencePort.class);
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final AgentCurrentSecurityContextResolver identities = mock(AgentCurrentSecurityContextResolver.class);
    private final ImApplicationPolicy identityPolicy = mock(ImApplicationPolicy.class);
    private final ImAccess membership = mock(ImAccess.class);
    private final ImUiQueries queries = mock(ImUiQueries.class);
    private final Instant now = Instant.parse("2026-10-22T00:00:00Z");
    private final AgentRun run = AgentRun.queue(701L, scope, 601L, 501L, 602L, 801L,
            "im:901", "a".repeat(64), new AgentRunIdentitySnapshotFactory().snapshot(context),
            now, now.plusSeconds(60)).start(301L, now).succeed(301L, now);
    private final AgentRunResult result = new AgentRunResult(702L, scope, 701L, 603L, 705L,
            706L, 1, "turn-701", "b".repeat(64), now, PrincipalType.SYSTEM, null, 801L);

    private ImAgentSourceAccess access(AgentOutputReferencePort provider, AgentSessionSourcePolicy policy) {
        return new ImAgentSourceAccess(runs, results, identities, identityPolicy,
                membership, queries, () -> policy, () -> provider,
                () -> mock(ImMessageService.class), jdbc);
    }

    @BeforeEach
    void canonicalResult() {
        when(identityPolicy.current(any())).thenAnswer(call -> call.getArgument(0));
        when(runs.findById(scope, run.id())).thenReturn(Optional.of(run));
        when(results.findByRunId(scope, run.id())).thenReturn(Optional.of(result));
    }

    @Test
    void noProviderKeepsOrdinaryTextAndExplicitCitationReadFails() {
        var access = access(null, sources);
        var text = ImContent.text("Literal [[source:901]] remains text");
        assertThat(access.project(run, 705L, 603L, result.finalDigest(), text)).isEqualTo(text);
        assertThatThrownBy(() -> access.resolve(context, 901L, 902L)).hasMessage("IM_CITATION_UNAVAILABLE");
        assertThatThrownBy(() -> access.read(context, 901L, 902L)).hasMessage("IM_CITATION_UNAVAILABLE");
        verifyNoInteractions(references, jdbc);
    }

    @Test
    void projectionRequiresExactAcceptedMessageStepAndDigest() {
        var access = access(references, sources);
        assertThatThrownBy(() -> access.project(run, 705L, 999L, result.finalDigest(), ImContent.text("answer")))
                .hasMessage("IM_AGENT_RESULT_UNAVAILABLE");
        assertThatThrownBy(() -> access.project(run, 999L, 603L, result.finalDigest(), ImContent.text("answer")))
                .hasMessage("IM_AGENT_RESULT_UNAVAILABLE");
        assertThatThrownBy(() -> access.project(run, 705L, 603L, "c".repeat(64), ImContent.text("answer")))
                .hasMessage("IM_AGENT_RESULT_UNAVAILABLE");
        verifyNoInteractions(references);
    }

    @Test
    void projectionUsesOnlyAcceptedProviderReferencesAndRejectsDuplicates() {
        when(references.acceptedReferences(run, 705L, 603L, result.finalDigest())).thenReturn(List.of(902L));
        var access = access(references, sources);
        var content = access.project(run, 705L, 603L, result.finalDigest(), ImContent.text("answer"));
        assertThat(content.parts().getLast().kind()).isEqualTo(ImMessageKind.CITATION);
        assertThat(content.parts().getLast().referenceId()).isEqualTo(902L);
        when(references.acceptedReferences(run, 705L, 603L, result.finalDigest())).thenReturn(List.of(902L, 902L));
        assertThatThrownBy(() -> access.project(run, 705L, 603L, result.finalDigest(), ImContent.text("answer")))
                .hasMessage("IM_AGENT_RESULT_UNAVAILABLE");
    }

    @Test
    void ordinaryStreamsStillRevalidateNativeSessionSourcesAndRejectMissingOrRevokedPolicy() {
        var access = access(null, sources);
        var imScope = new ImScope(101L, 201L);
        access.validateStream(context, imScope, run.id(), 705L);
        var key = new AgentSessionKey(scope, PrincipalType.SYS_USER, 301L, 601L, 501L);
        verify(sources).requireReadable(context, key);
        doThrow(new AgentRuntimePolicyException("AGENT_SESSION_SOURCE_UNAVAILABLE"))
                .when(sources).requireReadable(context, key);
        assertThatThrownBy(() -> access.authorizeResult(context, run, 705L)).hasMessage("IM_AGENT_RESULT_ACCESS_DENIED");
        doThrow(new SecurityException("external permission revoked"))
                .when(sources).requireReadable(context, key);
        assertThatThrownBy(() -> access.validateStream(context, imScope, run.id(), 705L))
                .hasMessage("AGENT_SESSION_SOURCE_UNAVAILABLE");
        assertThatThrownBy(() -> access(null, null).validateStream(context, imScope, run.id(), 705L))
                .hasMessage("AGENT_SESSION_SOURCE_UNAVAILABLE");
    }

    @Test
    void sameRequesterCannotReadResultsThroughARevokedSession() {
        doThrow(new ImException("IM_IDENTITY_UNAVAILABLE")).when(identityPolicy).current(context);

        assertThatThrownBy(() -> access(null, sources).authorizeResult(context, run, 705L))
                .hasMessage("IM_AGENT_RESULT_ACCESS_DENIED");

        verify(identityPolicy).current(context);
        verifyNoInteractions(sources);
    }

    @Test
    void sameRequesterReadsWithTheCurrentSessionInsteadOfTheOldRunSession() {
        var reader = ImIdentityAdapterTest.context(101L, 201L, 301L, 402L);

        access(null, sources).authorizeResult(reader, run, 705L);

        verify(identityPolicy).current(reader);
        verify(sources).requireReadable(reader, new AgentSessionKey(scope, PrincipalType.SYS_USER,
                301L, run.threadId(), run.agentReleaseId()));
        verifyNoInteractions(identities);
    }

    @Test
    void currentReaderIdentityOutagesRemainRetriable() {
        var outage = new DataAccessResourceFailureException("identity database unavailable");
        doThrow(outage).when(identityPolicy).current(context);

        assertThatThrownBy(() -> access(null, sources).authorizeResult(context, run, 705L))
                .isSameAs(outage);

        verifyNoInteractions(sources);
    }

    @Test
    void anotherAppCannotReadTheSameRunOrReuseAnotherAppsResult() {
        var other = ImIdentityAdapterTest.context(101L, 202L, 301L, 402L);
        assertThatThrownBy(() -> access(null, sources).validateStream(other, new ImScope(101L, 201L), run.id(), 705L))
                .hasMessage("AGENT_SESSION_SOURCE_UNAVAILABLE");
        assertThatThrownBy(() -> access(null, sources).validateStream(other, new ImScope(101L, 202L), run.id(), 705L))
                .hasMessage("AGENT_SESSION_SOURCE_UNAVAILABLE");
        verifyNoInteractions(sources);
    }

    @Test
    void handlerAssignmentDoesNotDelegateExternalSourceAuthority() {
        var handler = ImIdentityAdapterTest.context(101L, 201L, 302L, 402L);
        var imScope = new ImScope(101L, 201L);
        var dispatch = mock(ImDispatch.class);
        when(dispatch.conversationId()).thenReturn(901L);
        when(queries.dispatchByRun(imScope, run.id())).thenReturn(dispatch);
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), any(Object[].class))).thenReturn(true);

        assertThatThrownBy(() -> access(null, sources).validateStream(handler, imScope, run.id(), 705L))
                .hasMessage("AGENT_SESSION_SOURCE_UNAVAILABLE");

        verify(membership).requireHandler(handler, ImActor.from(handler), 901L);
        verifyNoInteractions(identities, sources);
    }

    @Test
    void nativeOnlyHandlerReadsRevalidateTheOriginalRequester() {
        var handler = ImIdentityAdapterTest.context(101L, 201L, 302L, 402L);
        var imScope = new ImScope(101L, 201L);
        var dispatch = mock(ImDispatch.class);
        when(dispatch.conversationId()).thenReturn(901L);
        when(queries.dispatchByRun(imScope, run.id())).thenReturn(dispatch);
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), any(Object[].class))).thenReturn(false);
        when(identities.resolve(run.identitySnapshot())).thenReturn(context);

        access(null, sources).validateStream(handler, imScope, run.id(), 705L);

        verify(membership).requireHandler(handler, ImActor.from(handler), 901L);
        verify(identities).resolve(run.identitySnapshot());
        verify(sources).requireReadable(context, new AgentSessionKey(scope, PrincipalType.SYS_USER,
                301L, run.threadId(), run.agentReleaseId()));
    }

    @Test
    void sourcePolicyOutagesRemainRetriableAndDoNotInvalidateTheSession() {
        var outage = new DataAccessResourceFailureException("source evidence database unavailable");
        doThrow(outage).when(sources).requireReadable(eq(context), any());

        assertThatThrownBy(() -> access(null, sources).validateStream(
                context, new ImScope(101L, 201L), run.id(), 705L)).isSameAs(outage);
        assertThatThrownBy(() -> access(null, sources).authorizeResult(context, run, 705L)).isSameAs(outage);

        verify(sources, never()).invalidate(any(), any(), any(), any());
    }

    @Test
    void citationsCannotReuseAnotherAppOrTenantsCanonicalResultEvenIfTheAdapterReturnsIt() {
        var value = new AgentOutputReferencePort.AgentOutputReference(902L, 701L, 603L,
                "external:docs/policy#rev2", "EXTERNAL_DOCUMENT", "Title", "source text");
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), any(Object[].class))).thenReturn(true);
        for (var other : List.of(ImIdentityAdapterTest.context(101L, 202L, 301L, 402L),
                ImIdentityAdapterTest.context(102L, 201L, 301L, 403L))) {
            var otherScope = new AgentRuntimeScope(other.tenantId(), other.appId());
            when(references.read(other, 902L)).thenReturn(value);
            when(results.findByRunId(otherScope, run.id())).thenReturn(Optional.of(result));

            assertThatThrownBy(() -> access(references, sources).resolve(other, 901L, 902L))
                    .hasMessage("IM_AGENT_RESULT_UNAVAILABLE");

            verify(results).findByRunId(otherScope, run.id());
        }
        verify(references, never()).acceptedReferences(any(), any(), any(), any());
        verifyNoInteractions(sources);
    }

    @Test
    void citationsRequireConversationAndCanonicalMessageAndCurrentSources() {
        var value = new AgentOutputReferencePort.AgentOutputReference(902L, 701L, 603L,
                "external:docs/policy#rev2", "EXTERNAL_DOCUMENT", "Title", "source text");
        when(references.read(context, 902L)).thenReturn(value);
        when(references.acceptedReferences(run, 705L, 603L, result.finalDigest())).thenReturn(List.of(902L));
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), any(Object[].class))).thenReturn(true);
        assertThat(access(references, sources).resolve(context, 901L, 902L)).isEqualTo(value);
        verify(sources).requireReadable(eq(context), any());
        when(references.acceptedReferences(run, 705L, 603L, result.finalDigest())).thenReturn(List.of());
        assertThatThrownBy(() -> access(references, sources).resolve(context, 901L, 902L))
                .hasMessage("IM_CITATION_UNAVAILABLE");
        when(references.acceptedReferences(run, 705L, 603L, result.finalDigest())).thenReturn(List.of(902L));
        when(references.read(context, 902L)).thenReturn(new AgentOutputReferencePort.AgentOutputReference(
                902L, 701L, 999L, "external:docs/other", "EXTERNAL_DOCUMENT", "Title", "other text"));
        assertThatThrownBy(() -> access(references, sources).resolve(context, 901L, 902L))
                .hasMessage("IM_CITATION_UNAVAILABLE");
        when(references.read(context, 902L)).thenReturn(value);
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), any(Object[].class))).thenReturn(false);
        assertThatThrownBy(() -> access(references, sources).resolve(context, 999L, 902L))
                .hasMessage("IM_CITATION_UNAVAILABLE");
    }

    @Test
    void externalAuthorizationRejectionIsUnavailableButProviderOutagesAreNotMasked() {
        when(references.read(context, 902L)).thenThrow(new SecurityException("private source denied"));
        assertThatThrownBy(() -> access(references, sources).resolve(context, 901L, 902L))
                .hasMessage("IM_CITATION_UNAVAILABLE");
        doThrow(new IllegalStateException("provider unavailable")).when(references).read(context, 902L);
        assertThatThrownBy(() -> access(references, sources).resolve(context, 901L, 902L))
                .isInstanceOf(IllegalStateException.class).hasMessage("provider unavailable");
    }

    @Test
    void externalOpaqueIdentifiersAreNotCoercedAndBodiesNeverAppearInDiagnostics() {
        var value = new AgentOutputReferencePort.AgentOutputReference(902L, 701L, 603L,
                "provider/doc:abc/version:v3", "EXTERNAL_DOCUMENT", "sensitive title", "sensitive body");
        assertThat(value.sourceReference()).isEqualTo("provider/doc:abc/version:v3");
        assertThat(value.toString()).doesNotContain("sensitive", "provider/");
        assertThatThrownBy(() -> new AgentOutputReferencePort.AgentOutputReference(902L, 701L, 603L,
                "", "EXTERNAL_DOCUMENT", "", "")).hasMessage("AGENT_OUTPUT_REFERENCE_INVALID");
        assertThatThrownBy(() -> new AgentOutputReferencePort.AgentOutputReference(902L, 701L, 603L,
                "external:doc/1", "EXTERNAL_DOCUMENT", " ", "source text"))
                .hasMessage("AGENT_OUTPUT_REFERENCE_INVALID");
        assertThatThrownBy(() -> new AgentOutputReferencePort.AgentOutputReference(902L, 701L, 603L,
                "external:doc/1", "EXTERNAL_DOCUMENT", "Title", " "))
                .hasMessage("AGENT_OUTPUT_REFERENCE_INVALID");
    }
}
