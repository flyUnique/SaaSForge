package io.saasforge.app.im;

import io.saasforge.app.im.config.ImStreamingConfiguration;
import io.saasforge.app.im.stream.ImEventService;
import io.saasforge.app.im.stream.ImSseFrameProbe;
import io.saasforge.im.core.ImExecutionIdentity;
import io.saasforge.im.core.ImScope;
import io.saasforge.app.im.stream.ImSseService;
import io.saasforge.app.im.web.ImStreamController;
import io.saasforge.app.web.AbstractWebMvcSliceTest;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import java.time.Instant;
import java.util.List;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers=ImStreamController.class,properties={"saasforge.auth.token-secret=im-stream-mvc-fixture-secret",
        "saasforge.web.time-zone=Asia/Tokyo", "saasforge.web.datetime-format=yyyy/MM/dd HH:mm:ss"})
class ImStreamWebMvcTest extends AbstractWebMvcSliceTest {
    @org.springframework.beans.factory.annotation.Autowired io.saasforge.app.web.config.WebDateTimeProperties webDateTime;
    @MockitoBean ImEventService events;
    @MockitoBean ImSseService streams;
    @Test void eventCursorInvocationAndAttemptSequenceSerializeWithoutNumericIdLoss() throws Exception {
        when(events.replay(any(io.saasforge.security.SecurityContext.class),anyLong(),anyLong(),anyInt())).thenReturn(new ImEventService.Page(List.of(
                new ImEventService.Event(9007199254740993L,"STREAM_DELTA",88L,99L,null,123L,1,1L,"hello","ACTIVE",Instant.EPOCH,null,7L,null)),9007199254740993L,false));
        mockMvc.perform(get("/api/v1/im/conversations/88/events").header("Authorization",bearer(ImIdentityAdapterTest.context(11L,22L,33L,44L))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.nextCursor").value("9007199254740993"))
                .andExpect(jsonPath("$.data.items[0].invocationId").value("123"))
                .andExpect(jsonPath("$.data.items[0].sequence").value("1"));
    }
    @Test void emittedFrameMatchesRestReplayIncludingLargeLongsNullsAndConfiguredTime() throws Exception {
        var context = ImIdentityAdapterTest.context(11L, 22L, 33L, 44L);
        var identity = new ImExecutionIdentity("fixture", new ImScope(11L, 22L), 33L, 44L);
        var event = new ImEventService.Event(9007199254740993L, "STREAM_DELTA", 9007199254740994L,
                9007199254740995L, null, 9007199254740996L, 2, 9007199254740997L, "hello", "ACTIVE",
                Instant.parse("2026-09-09T01:02:03Z"), Instant.parse("2026-09-09T01:12:03Z"), 7L, null);
        var empty = new ImEventService.Event(9007199254740998L, "MODE", 88L, null, "BOT", null,
                null, null, null, null, Instant.parse("2026-09-09T01:02:04Z"), null, null, "BOT:null");
        for (var value : List.of(event, empty)) {
            var page = new ImEventService.Page(List.of(value), value.cursor(), false);
            when(events.capture(any(), anyLong())).thenReturn(identity);
            when(events.replay(any(ImExecutionIdentity.class), anyLong(), anyLong(), anyInt())).thenAnswer(call ->
                    (long) call.getArgument(2) < value.cursor() ? page : new ImEventService.Page(List.of(), value.cursor(), false));
            when(events.replay(any(io.saasforge.security.SecurityContext.class), anyLong(), anyLong(), anyInt())).thenReturn(page);
            var rest = objectMapper.readTree(mockMvc.perform(get("/api/v1/im/conversations/88/events")
                    .header("Authorization", bearer(context))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString())
                    .path("data").path("items").get(0);
            try (var actualStream = new ImStreamingConfiguration().imSse(events, objectMapper, webDateTime, new io.saasforge.app.im.stream.ImSseService.ReplayReads(org.springframework.transaction.support.TransactionOperations.withoutTransaction()))) {
                var frame = ImSseFrameProbe.firstFrame(actualStream, context, 88L, value.cursor() - 1);
                org.assertj.core.api.Assertions.assertThat(frame).startsWith("id: " + value.cursor() + "\nevent: " + value.kind() + "\ndata: ");
                var streamed = objectMapper.readTree(frame.substring(frame.indexOf("data: ") + 6).trim());
                org.assertj.core.api.Assertions.assertThat(streamed).isEqualTo(rest);
            }
            org.assertj.core.api.Assertions.assertThat(rest.path("cursor").isTextual()).isTrue();
            if (value == event) {
                for (String field : List.of("referenceId", "runId", "invocationId", "sequence", "ttftMillis")) {
                    org.assertj.core.api.Assertions.assertThat(rest.path(field).isTextual()).as(field).isTrue();
                }
                org.assertj.core.api.Assertions.assertThat(rest.path("attemptNo").isInt()).isTrue();
                org.assertj.core.api.Assertions.assertThat(rest.path("attemptNo").intValue()).isEqualTo(2);
                org.assertj.core.api.Assertions.assertThat(rest.path("state").isNull()).isTrue();
            } else {
                for (String field : List.of("runId", "invocationId", "sequence", "ttftMillis", "attemptNo", "bodyExpiresAt")) {
                    org.assertj.core.api.Assertions.assertThat(rest.path(field).isNull()).as(field).isTrue();
                }
            }
            org.assertj.core.api.Assertions.assertThat(rest.path("occurredAt").asText()).startsWith("2026/09/09 10:02:");
        }
        // The general mapper is still the one used by AI, persistence and canonical digests.
        org.assertj.core.api.Assertions.assertThat(objectMapper.readTree(objectMapper.writeValueAsString(event)).path("runId").isIntegralNumber()).isTrue();
    }

    @Test void invalidLastEventIdCannotStartAStream() throws Exception {
        mockMvc.perform(get("/api/v1/im/conversations/88/stream").header("Last-Event-ID","-1")
                .header("Authorization",bearer(ImIdentityAdapterTest.context(11L,22L,33L,44L))))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(streams);
    }
}
