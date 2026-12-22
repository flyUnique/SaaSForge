package io.saasforge.app.im.web;

import io.saasforge.app.im.stream.ImAgUiEvents;
import io.saasforge.app.im.stream.ImEventService;
import io.saasforge.app.im.stream.ImSseService;
import io.saasforge.app.web.config.WebDateTimeProperties;
import io.saasforge.app.web.config.WebJsonMapper;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.app.web.support.BoundedRequestBodyReader;
import io.saasforge.im.core.ImException;
import io.saasforge.im.core.ImRules;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContextHolder;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.ObjectMapper;

@RestController
@RequestMapping("/api/v1/im/conversations/{id}/ag-ui")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public final class ImAgUiController {
    private final ObjectProvider<ImApiService> services;
    private final ObjectProvider<ImEventService> events;
    private final ObjectProvider<ImSseService> streams;
    private final ObjectMapper json;
    private final ImRequestCodec codec = new ImRequestCodec();

    public ImAgUiController(ObjectProvider<ImApiService> services, ObjectProvider<ImEventService> events,
            ObjectProvider<ImSseService> streams, ObjectMapper json, WebDateTimeProperties time) {
        this.services = services;
        this.events = events;
        this.streams = streams;
        this.json = WebJsonMapper.copyOf(json, time);
    }

    @ModelAttribute
    public void noCache(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
    }

    @GetMapping("/messages")
    @RequirePermission(permissionCode = "im:conversation:read", resourceCode = "im", scope = DataScopeType.ALL)
    public WebResponse<Map<String, Object>> messages(@PathVariable String id,
            @RequestParam(required = false) String after, @RequestParam(required = false) String before,
            @RequestParam(defaultValue = "20") int limit) {
        ImRules.require(after == null || before == null, "IM_CURSOR_INVALID");
        var context = SecurityContextHolder.requireContext();
        Long conversation = ImRequestCodec.id(id);
        var messages = before == null
                ? required(services).messages(context, conversation, ImRequestCodec.cursor(after == null ? "0" : after), limit)
                : required(services).recentMessages(context, conversation, ImRequestCodec.cursor(before), limit);
        return WebResponse.success(ImAgUiEvents.snapshot(messages));
    }

    @GetMapping("/messages/{messageId}")
    @RequirePermission(permissionCode = "im:conversation:read", resourceCode = "im", scope = DataScopeType.ALL)
    public WebResponse<Map<String, Object>> message(@PathVariable String id, @PathVariable String messageId) {
        var context = SecurityContextHolder.requireContext();
        var message = required(services).message(context, ImRequestCodec.id(messageId));
        ImRules.require(message.conversationId().equals(ImRequestCodec.id(id)), "IM_MESSAGE_NOT_FOUND");
        return WebResponse.success(ImAgUiEvents.snapshot(List.of(message)));
    }

    public record Replay(List<Map<String, Object>> items, Long nextCursor, boolean hasMore) {}

    @GetMapping("/events")
    @RequirePermission(permissionCode = "im:conversation:read", resourceCode = "im", scope = DataScopeType.ALL)
    public WebResponse<Replay> events(@PathVariable String id, @RequestParam(defaultValue = "0") String after,
            @RequestParam(defaultValue = "50") int limit) {
        Long conversation = ImRequestCodec.id(id);
        var page = required(events).replay(SecurityContextHolder.requireContext(), conversation, ImRequestCodec.cursor(after), limit);
        var items = page.items().stream()
                .map(event -> Map.<String, Object>of("id", event.cursor().toString(), "event", ImAgUiEvents.event(conversation, event)))
                .toList();
        return WebResponse.success(new Replay(items, page.nextCursor(), page.hasMore()));
    }

    @GetMapping(value = "/stream", produces = "text/event-stream")
    @RequirePermission(permissionCode = "im:conversation:read", resourceCode = "im", scope = DataScopeType.ALL)
    public void stream(@PathVariable String id, @RequestHeader(value = "Last-Event-ID", required = false) String lastId,
            @RequestParam(defaultValue = "0") String after, HttpServletRequest request, HttpServletResponse response) throws IOException {
        required(streams).connectAgUi(SecurityContextHolder.requireContext(), ImRequestCodec.id(id),
                ImRequestCodec.cursor(lastId == null ? after : lastId), request, response);
    }

    @PostMapping(value = "/runs", consumes = "application/json", produces = "text/event-stream")
    @RequirePermission(permissionCode = "im:message:send", resourceCode = "im", scope = DataScopeType.ALL)
    public void run(@PathVariable String id, @RequestParam(defaultValue = "true") boolean follow,
            HttpServletRequest request, HttpServletResponse response) throws IOException {
        var context = SecurityContextHolder.requireContext();
        Long conversation = ImRequestCodec.id(id);
        var input = input(request, conversation);
        var api = required(services);
        var command = input.send(codec);
        String runId = input.runId();
        if (!follow) {
            var receipt = api.send(context, conversation, command);
            writeSse(response, List.of(ImAgUiEvents.started(conversation, runId, receipt)));
            return;
        }
        // Capture an authorized cursor before the send can produce events.
        long after = required(events).head(context, conversation);
        required(streams).connectRun(context, conversation, after, runId, () -> api.send(context, conversation, command),
                (current, dispatchId) -> {
                    var result = api.agUiResult(current, conversation, dispatchId);
                    return ImAgUiEvents.completed(conversation, runId, result.outcome(), result.failureCode(), result.reply());
                }, request, response);
    }

    @PostMapping(value = "/human-replies", consumes = "application/json", produces = "text/event-stream")
    @RequirePermission(permissionCode = "im:conversation:handle", resourceCode = "im", scope = DataScopeType.ALL)
    public void humanReply(@PathVariable String id, HttpServletRequest request, HttpServletResponse response) throws IOException {
        Long conversation = ImRequestCodec.id(id);
        var input = input(request, conversation);
        var receipt = required(services).humanReply(SecurityContextHolder.requireContext(), conversation, input.humanReply(codec));
        writeSse(response, List.of(ImAgUiEvents.started(conversation, input.runId(), receipt),
                ImAgUiEvents.finished(conversation, input.runId(), "success")));
    }

    private void writeSse(HttpServletResponse response, List<Map<String, Object>> events) throws IOException {
        response.setContentType("text/event-stream");
        response.setCharacterEncoding("UTF-8");
        response.setHeader("X-Accel-Buffering", "no");
        var writer = response.getWriter();
        for (var event : events) {
            writer.write("data: " + json.writeValueAsString(event) + "\n\n");
        }
        writer.flush();
    }

    private ImAgUiInput input(HttpServletRequest request, Long conversation) throws IOException {
        var input = codec.read(BoundedRequestBodyReader.read(request, 65536), ImAgUiInput.class);
        ImRules.require(input != null, "IM_REQUEST_INVALID");
        input.validate(conversation);
        return input;
    }

    private static <T> T required(ObjectProvider<T> provider) {
        T value = provider.getIfAvailable();
        if (value == null) {
            throw new ImException("IM_FEATURE_UNAVAILABLE");
        }
        return value;
    }
}
