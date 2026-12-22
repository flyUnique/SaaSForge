package io.saasforge.app.agent.web;

import io.saasforge.agent.application.query.AgentRuntimeViews;
import io.saasforge.agent.application.thread.AgentConversationQueryService;
import io.saasforge.agent.application.thread.AgentConversationViews;
import io.saasforge.agent.core.run.AgentExecutionPurpose;
import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.run.AgentRunStepType;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.agent.core.thread.AgentMessageRole;
import io.saasforge.app.agent.stream.AgentConversationStreamService;
import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.AuthorizationRequest;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PermissionDecision;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = AgentConversationController.class,
        properties = {
                "saasforge.auth.token-secret=agent-conversation-web-test-secret-with-enough-length",
                "saasforge.auth.token-ttl=30m"
        })
class AgentConversationWebMvcTest extends AbstractWebMvcSliceTest {
    private static final String PATH = "/api/v1/agent-threads/6001/conversation";
    private static final String CURSOR = "a".repeat(64);
    private static final long LARGE_ID = 9_007_199_254_740_993L;
    private static final Instant NOW = Instant.parse("2026-11-28T12:00:00Z");

    @MockitoBean
    private AgentConversationQueryService query;
    @MockitoBean
    private AgentConversationStreamService stream;

    @Test
    void returnsUncachedSnapshotWithStringIdsAndAuthorizedNestedMessage() throws Exception {
        var head = head();
        var summary = new AgentRuntimeViews.MessageSummary(
                LARGE_ID, 6001L, LARGE_ID, 3, AgentMessageRole.ASSISTANT, AgentDataClassification.INTERNAL,
                "answer", true, NOW.plusSeconds(60), null, PrincipalType.SYSTEM, null, NOW);
        var message = new AgentConversationViews.Message(summary, new JsonMapper().createObjectNode().put("text", "answer"));
        when(query.snapshot(any(), eq(6001L), eq(4L), eq(20))).thenReturn(
                new AgentConversationViews.Snapshot(head, List.of(message), List.of(head.latestRun()), 3L, false));

        mockMvc.perform(get(PATH).param("beforeSequence", "4")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext())))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.data.head.threadId").value("6001"))
                .andExpect(jsonPath("$.data.head.lastMessageSequence").value("3"))
                .andExpect(jsonPath("$.data.head.cursor").value(CURSOR))
                .andExpect(jsonPath("$.data.head.latestRun.approvalIds[0]").value(Long.toString(LARGE_ID)))
                .andExpect(jsonPath("$.data.messages[0].summary.messageId").value(Long.toString(LARGE_ID)))
                .andExpect(jsonPath("$.data.messages[0].summary.messageSequence").value("3"))
                .andExpect(jsonPath("$.data.messages[0].content.text").value("answer"))
                .andExpect(jsonPath("$.data.head.assistantSourceUnavailable").value(false))
                .andExpect(jsonPath("$.data.head.executionPurpose").value("PREVIEW"))
                .andExpect(jsonPath("$.data.head.approvalReadAllowed").value(true))
                .andExpect(jsonPath("$.data.runs[0].runId").value(Long.toString(LARGE_ID)))
                .andExpect(jsonPath("$.data.nextBeforeSequenceExclusive").value("3"))
                .andExpect(jsonPath("$.data.assistantContentUnavailable").value(false));

        var call = ArgumentCaptor.forClass(AuthorizationRequest.class);
        verify(authorizationPort).authorize(any(), call.capture());
        assertThat(call.getValue().permissionCode()).isEqualTo("agent:run:read");
        assertThat(call.getValue().resourceCode()).isEqualTo("agent:run");
        assertThat(call.getValue().requiredScope()).isEqualTo(DataScopeType.ALL);
        assertThat(call.getValue().resourceTenantId()).isEqualTo(11L);
    }

    @Test
    void streamUsesTheOpaqueCursorAndSerializesHeadOnly() throws Exception {
        SseEmitter emitter = new SseEmitter(1_000L);
        when(stream.open(any(), eq(6001L), eq(CURSOR))).thenReturn(emitter);
        var result = mockMvc.perform(get(PATH + "/stream")
                        .header("Last-Event-ID", CURSOR)
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext()))
                        .accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(header().string("X-Accel-Buffering", "no"))
                .andExpect(request().asyncStarted())
                .andReturn();

        emitter.send(SseEmitter.event().id(CURSOR).name("conversation").data(head()));
        emitter.complete();
        mockMvc.perform(asyncDispatch(result))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("id:" + CURSOR)))
                .andExpect(content().string(containsString("event:conversation")))
                .andExpect(content().string(containsString("\"runId\":\"" + LARGE_ID + "\"")))
                .andExpect(content().string(containsString("\"approvalReadAllowed\":true")))
                .andExpect(content().string(not(containsString("\"messages\""))));
    }

    @Test
    void rejectsMalformedSseCursorAndReturnsJsonOnInitialAuthorityFailure() throws Exception {
        mockMvc.perform(get(PATH + "/stream")
                        .header("Last-Event-ID", CURSOR.toUpperCase(java.util.Locale.ROOT))
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext()))
                        .accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));
        verifyNoInteractions(stream);

        when(stream.open(any(), eq(6001L), isNull()))
                .thenThrow(new ApplicationException(ErrorType.NOT_FOUND, "AGENT_THREAD_NOT_FOUND", "thread not found"));
        mockMvc.perform(get(PATH + "/stream")
                        .header("Last-Event-ID", "")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext()))
                        .accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("AGENT_THREAD_NOT_FOUND"));
    }

    @Test
    void rejectsMissingPermissionBeforeSnapshotOrStreamServices() throws Exception {
        mockMvc.perform(get(PATH)).andExpect(status().isUnauthorized());
        when(authorizationPort.authorize(any(), any()))
                .thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "missing permission"));
        mockMvc.perform(get(PATH)
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext())))
                .andExpect(status().isForbidden());
        mockMvc.perform(get(PATH + "/stream")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext()))
                        .accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(status().isForbidden());
        verifyNoInteractions(query, stream);
    }

    private static AgentConversationViews.Head head() {
        return new AgentConversationViews.Head(6001L, AgentExecutionPurpose.PREVIEW, 3L, CURSOR, null, false, true,
                new AgentConversationViews.Turn(
                LARGE_ID, 8001L, null, AgentRunStatus.RUNNING, AgentRunStepType.MODEL, null, List.of(LARGE_ID)));
    }

    private static SecurityContext agentContext() {
        return new SecurityContext(
                new TenantContext(11L, "admin-11", "ADMIN", "Admin 11", 0L),
                new AppContext(22L, "platform", "Platform Console", 0L),
                Set.of(11L),
                new SecurityActor(PrincipalType.SYS_USER, 501L, "Ada", "INTERNAL"),
                Set.of(SecurityRoles.SUPER_ADMIN),
                Set.of("agent:run:read"),
                List.of(new SecurityDataScope("agent:run", DataScopeType.ALL, null)),
                null,
                Set.of(),
                Set.of(),
                "trace-agent-conversation-web",
                AuthenticationMethod.BEARER,
                8501L
        );
    }
}
