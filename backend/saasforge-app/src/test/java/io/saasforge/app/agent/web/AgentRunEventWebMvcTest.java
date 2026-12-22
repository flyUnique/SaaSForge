package io.saasforge.app.agent.web;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.application.event.AgentRunEventQueryService;
import io.saasforge.agent.application.query.AgentRuntimeViews;
import io.saasforge.agent.core.run.AgentRunEventTypes;
import io.saasforge.app.agent.stream.AgentRunEventStreamService;
import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.AuthorizationRequest;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PermissionDecision;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = AgentRunEventStreamController.class,
        properties = {
                "saasforge.auth.token-secret=agent-run-event-web-test-secret-with-enough-length",
                "saasforge.auth.token-ttl=30m"
        }
)
class AgentRunEventWebMvcTest extends AbstractWebMvcSliceTest {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();
    private static final Instant NOW = Instant.parse("2026-08-27T12:10:00Z");

    @MockitoBean
    private AgentRunEventQueryService eventQueryService;

    @MockitoBean
    private AgentRunEventStreamService streamService;

    @Test
    void pollsEventsWithStringIdsDurableSequenceAndSafePayloadOnly() throws Exception {
        when(eventQueryService.findAfter(any(), eq(6001L), eq(1L), eq(2)))
                .thenReturn(new AgentRuntimeViews.EventPage(
                        List.of(event(7002L, 6001L, 2L, AgentRunEventTypes.MODEL_TURN_ACCEPTED)),
                        2L
                ));

        mockMvc.perform(get("/api/v1/agent-runs/6001/events")
                        .param("afterSequence", "1")
                        .param("limit", "2")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:run:read")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].eventId").value("7002"))
                .andExpect(jsonPath("$.data.items[0].runId").value("6001"))
                .andExpect(jsonPath("$.data.items[0].sequence").value("2"))
                .andExpect(jsonPath("$.data.items[0].eventType").value(AgentRunEventTypes.MODEL_TURN_ACCEPTED))
                .andExpect(jsonPath("$.data.items[0].safePayload.phase").value(AgentRunEventTypes.MODEL_TURN_ACCEPTED))
                .andExpect(jsonPath("$.data.nextAfterSequence").value("2"))
                .andExpect(content().string(not(containsString("token-delta"))))
                .andExpect(content().string(not(containsString("secret"))));

        verify(eventQueryService).findAfter(any(), eq(6001L), eq(1L), eq(2));
        assertAuthorization("agent:run:read", "agent:run");
    }

    @Test
    void streamAcceptsEqualLastEventIdAndAfterSequenceBeforeOpeningEmitter() throws Exception {
        when(streamService.open(any(), eq(6001L), eq(9L))).thenReturn(new SseEmitter(1_000L));

        mockMvc.perform(get("/api/v1/agent-runs/6001/stream")
                        .param("afterSequence", "9")
                        .header("Last-Event-ID", "9")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:run:read"))))
                        .accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(status().isOk())
                .andExpect(request().asyncStarted());

        verify(streamService).open(any(), eq(6001L), eq(9L));
        assertAuthorization("agent:run:read", "agent:run");
    }

    @Test
    void streamWritesSafeEventWithStringIdsThroughNativeMvcConverter() throws Exception {
        SseEmitter emitter = new SseEmitter(1_000L);
        when(streamService.open(any(), eq(6001L), eq(0L))).thenReturn(emitter);
        var result = mockMvc.perform(get("/api/v1/agent-runs/6001/stream")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:run:read"))))
                        .accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(status().isOk())
                .andExpect(request().asyncStarted())
                .andReturn();

        emitter.send(SseEmitter.event().id("9007199254740993")
                .name(AgentRunEventTypes.MODEL_TURN_ACCEPTED)
                .data(event(9_007_199_254_740_993L, 6001L, 9_007_199_254_740_993L,
                        AgentRunEventTypes.MODEL_TURN_ACCEPTED)));
        emitter.complete();

        mockMvc.perform(asyncDispatch(result))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("\"eventId\":\"9007199254740993\"")))
                .andExpect(content().string(containsString("\"sequence\":\"9007199254740993\"")))
                .andExpect(content().string(containsString("\"phase\":\"MODEL_TURN_ACCEPTED\"")))
                .andExpect(content().string(not(containsString("secret"))));
    }

    @Test
    void streamRejectsConflictingOrMalformedCursorsBeforeOpeningEmitter() throws Exception {
        mockMvc.perform(get("/api/v1/agent-runs/6001/stream")
                        .param("afterSequence", "10")
                        .header("Last-Event-ID", "9")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:run:read"))))
                        .accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));

        mockMvc.perform(get("/api/v1/agent-runs/6001/stream")
                        .param("afterSequence", "not-decimal")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of("agent:run:read"))))
                        .accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));

        verifyNoInteractions(streamService);
    }

    @Test
    void rejectsUnauthorizedAndMissingPermissionBeforeEventServices() throws Exception {
        mockMvc.perform(get("/api/v1/agent-runs/6001/events"))
                .andExpect(status().isUnauthorized());

        when(authorizationPort.authorize(any(), any()))
                .thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "missing permission"));
        mockMvc.perform(get("/api/v1/agent-runs/6001/events")
                        .header(HttpHeaders.AUTHORIZATION, bearer(agentContext(Set.of()))))
                .andExpect(status().isForbidden());

        verifyNoInteractions(eventQueryService, streamService);
    }

    private void assertAuthorization(String permissionCode, String resourceCode) {
        ArgumentCaptor<AuthorizationRequest> captor = ArgumentCaptor.forClass(AuthorizationRequest.class);
        verify(authorizationPort, org.mockito.Mockito.atLeastOnce()).authorize(any(), captor.capture());
        AuthorizationRequest request = captor.getAllValues().getLast();
        assertThat(request.permissionCode()).isEqualTo(permissionCode);
        assertThat(request.resourceCode()).isEqualTo(resourceCode);
        assertThat(request.requiredScope()).isEqualTo(DataScopeType.ALL);
        assertThat(request.resourceTenantId()).isEqualTo(11L);
    }

    private static AgentRuntimeViews.EventView event(Long eventId, Long runId, Long sequence, String eventType) {
        return new AgentRuntimeViews.EventView(
                eventId,
                runId,
                sequence,
                eventType,
                OBJECT_MAPPER.createObjectNode().put("phase", eventType),
                NOW
        );
    }

    private static SecurityContext agentContext(Set<String> permissions) {
        return new SecurityContext(
                new TenantContext(11L, "admin-11", "ADMIN", "Admin 11", 0L),
                new AppContext(22L, "platform", "Platform Console", 0L),
                Set.of(11L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 501L, "Ada", "INTERNAL"),
                Set.of(SecurityRoles.SUPER_ADMIN),
                permissions,
                List.of(new SecurityDataScope("agent:run", DataScopeType.ALL, null)),
                null,
                Set.of(),
                Set.of(),
                "trace-agent-run-event-web",
                AuthenticationMethod.BEARER,
                8501L
        );
    }
}
