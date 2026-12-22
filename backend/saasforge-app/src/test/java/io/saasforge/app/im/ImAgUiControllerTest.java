package io.saasforge.app.im;

import io.saasforge.app.im.stream.ImEventService;
import io.saasforge.app.im.stream.ImSseService;
import io.saasforge.app.im.web.ImAgUiController;
import io.saasforge.app.im.web.ImApiService;
import io.saasforge.app.im.web.ImRequests;
import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.im.application.ImMessageService;
import io.saasforge.im.core.ImContent;
import io.saasforge.im.core.ImDeliveryState;
import io.saasforge.im.core.ImDispatchState;
import io.saasforge.im.core.ImMessageRole;
import io.saasforge.im.core.ImMode;
import io.saasforge.im.core.ImVisibility;
import java.time.Instant;
import java.util.List;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = ImAgUiController.class, properties = "saasforge.auth.token-secret=im-agui-mvc-fixture-secret")
class ImAgUiControllerTest extends AbstractWebMvcSliceTest {
    private static final String THREAD = "/api/v1/im/conversations/88/ag-ui";
    private static final String RUN_INPUT = """
            {"threadId":"88","runId":"retry-id","protocolVersion":"1.0","context":[],"tools":[],
             "messages":[{"id":"input","role":"user","content":[{"type":"text","text":"hello"}]}]}
            """;

    @MockitoBean ImApiService api;
    @MockitoBean ImEventService events;
    @MockitoBean ImSseService streams;

    @Test
    void submitsStandardInputWithItsOriginalIdempotencyKey() throws Exception {
        var receipt = new ImMessageService.Acceptance(91L, 92L, 1L, ImDispatchState.QUEUED, ImMode.BOT, false, false);
        when(api.send(any(), eq(88L), any())).thenReturn(receipt);
        doAnswer(call -> {
            Supplier<?> submit = call.getArgument(4);
            assertThat(submit.get()).isEqualTo(receipt);
            return null;
        }).when(streams).connectRun(any(), eq(88L), eq(0L), eq("retry-id"), any(), any(), any(), any());

        mockMvc.perform(run(RUN_INPUT)).andExpect(status().isOk());

        verify(api).send(any(), eq(88L), eq(new ImRequests.Send("retry-id", ImContent.text("hello"), null, null)));
    }

    @Test
    void receiptOnlySendUsesNoSubscriptionPermit() throws Exception {
        var receipt = new ImMessageService.Acceptance(91L, 92L, 1L, ImDispatchState.QUEUED, ImMode.BOT, false, false);
        when(api.send(any(), eq(88L), any())).thenReturn(receipt);
        String withHistory = RUN_INPUT.replace("\"messages\":[", """
                "messages":[{"id":"prior","role":"assistant","content":"client history"},
                """);
        var body = mockMvc.perform(run(withHistory).param("follow", "false"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(body).contains("\"type\":\"RUN_STARTED\"", "\"dispatchId\":\"92\"");
        verify(api).send(any(), eq(88L), eq(new ImRequests.Send("retry-id", ImContent.text("hello"), null, null)));
        verifyNoInteractions(events, streams);
    }

    @Test
    void rejectsMismatchedThreadAndClientSuppliedAuthorityBeforeAdmission() throws Exception {
        for (String invalid : List.of(RUN_INPUT.replace("\"threadId\":\"88\"", "\"threadId\":\"89\""),
                RUN_INPUT.replace("\"role\":\"user\"", "\"role\":\"assistant\""),
                RUN_INPUT.replace("\"tools\":[]", "\"tools\":[{\"name\":\"fake\"}]"),
                RUN_INPUT.replace("\"context\":[]", "\"appId\":\"91\",\"context\":[]"))) {
            mockMvc.perform(run(invalid)).andExpect(status().isBadRequest());
        }
        mockMvc.perform(run(" ".repeat(65537))).andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.code").value("PAYLOAD_TOO_LARGE"));
        verifyNoInteractions(api, events, streams);
    }

    @Test
    void projectsAuthorizedMessagesAndReplayWithStringIdsAndNumericProtocolTimestamp() throws Exception {
        var message = new ImMessageService.View(9007199254740993L, 88L, 9007199254740994L, ImMessageRole.BOT,
                null, 33L, ImVisibility.RECIPIENT, false, null, 92L, ImContent.text("canonical"),
                Instant.EPOCH, ImMessageService.ContentStatus.AVAILABLE);
        when(api.recentMessages(any(), eq(88L), eq(0L), eq(20))).thenReturn(List.of(message));
        mockMvc.perform(get(THREAD + "/messages?before=0").header("Authorization", token()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.type").value("MESSAGES_SNAPSHOT"))
                .andExpect(jsonPath("$.data.messages[0].id").value("9007199254740993"))
                .andExpect(jsonPath("$.data.messages[0].role").value("assistant"))
                .andExpect(jsonPath("$.data.messages[0].content").value("canonical"))
                .andExpect(jsonPath("$.data.messages[0].metadata['saasforge.im'].sequenceNo").value("9007199254740994"));
        when(api.message(any(), eq(message.id()))).thenReturn(message);
        mockMvc.perform(get("/api/v1/im/conversations/89/ag-ui/messages/" + message.id())
                .header("Authorization", token())).andExpect(status().isNotFound());

        var fragment = new ImEventService.Event(9007199254740993L, "STREAM_DELTA", 89L, 92L, null, 95L, 1,
                1L, "hello", "ACTIVE", Instant.EPOCH, null, null, null);
        when(events.replay(any(io.saasforge.security.SecurityContext.class), eq(88L), eq(0L), eq(50)))
                .thenReturn(new ImEventService.Page(List.of(fragment), fragment.cursor(), false));
        mockMvc.perform(get(THREAD + "/events").header("Authorization", token()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items[0].id").value("9007199254740993"))
                .andExpect(jsonPath("$.data.items[0].event.type").value("TEXT_MESSAGE_CONTENT"))
                .andExpect(jsonPath("$.data.items[0].event.timestamp").isNumber())
                .andExpect(jsonPath("$.data.items[0].event.delta").value("hello"))
                .andExpect(jsonPath("$.data.items[0].event.metadata['saasforge.im'].invocationId").value("95"));
    }

    @Test
    void returnsHumanReplyReceiptAsSseWithWebIdTranscoding() throws Exception {
        when(api.humanReply(any(), eq(88L), any())).thenReturn(
                new ImMessageService.HumanAcceptance(9007199254740993L, 92L, 1L, ImDeliveryState.PENDING, false));
        String input = RUN_INPUT.replace("\"context\":[]", """
                "forwardedProps":{"saasforge":{"recipientDispatchId":"91"}},"context":[]
                """);
        var body = mockMvc.perform(post(THREAD + "/human-replies").header("Authorization", token())
                .accept("text/event-stream").contentType("application/json").content(input))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        var frames = body.lines().filter(line -> line.startsWith("data: ")).map(line -> objectMapper.readTree(line.substring(6))).toList();
        assertThat(frames).hasSize(2);
        assertThat(frames.getFirst().path("type").asText()).isEqualTo("RUN_STARTED");
        assertThat(frames.getFirst().path("metadata").path("saasforge.im").path("accepted").path("messageId").isTextual()).isTrue();
        assertThat(frames.getLast().path("type").asText()).isEqualTo("RUN_FINISHED");
    }

    private MockHttpServletRequestBuilder run(String body) {
        return post(THREAD + "/runs").header("Authorization", token())
                .accept("text/event-stream").contentType("application/json").content(body);
    }

    private String token() {
        return bearer(ImIdentityAdapterTest.context(11L, 22L, 33L, 44L));
    }
}
