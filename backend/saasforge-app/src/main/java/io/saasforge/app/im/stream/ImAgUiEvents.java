package io.saasforge.app.im.stream;

import io.saasforge.im.application.ImMessageService;
import io.saasforge.im.core.ImMessageKind;
import io.saasforge.im.core.ImMessageRole;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import tools.jackson.databind.node.LongNode;

/** AG-UI 1.0 projection of authorized IM facts. Business metadata uses the saasforge.im namespace. */
public final class ImAgUiEvents {
    public static final String NAMESPACE = "saasforge.im";

    private ImAgUiEvents() {}

    public static Map<String, Object> snapshot(List<ImMessageService.View> messages) {
        return Map.of("type", "MESSAGES_SNAPSHOT", "messages", messages.stream().map(ImAgUiEvents::message).toList());
    }

    private static Map<String, Object> message(ImMessageService.View message) {
        return Map.of("id", message.id().toString(),
                "role", message.role() == ImMessageRole.USER ? "user" : "assistant",
                "content", text(message), "metadata", Map.of(NAMESPACE, message));
    }

    private static String text(ImMessageService.View message) {
        return message.content() == null ? "" : message.content().parts().stream()
                .filter(part -> part.kind() == ImMessageKind.TEXT)
                .map(part -> part.text())
                .collect(Collectors.joining("\n\n"));
    }

    public static List<Map<String, Object>> completed(Long thread, String run, String outcome,
            String failureCode, ImMessageService.View reply) {
        if (failureCode != null) {
            return List.of(failed(failureCode));
        }
        var terminal = finished(thread, run, outcome);
        if (reply == null) {
            return List.of(terminal);
        }
        String id = reply.id().toString();
        String content = text(reply);
        var result = new ArrayList<Map<String, Object>>();
        result.add(Map.of("type", "TEXT_MESSAGE_START", "messageId", id, "role", "assistant"));
        if (!content.isEmpty()) {
            result.add(Map.of("type", "TEXT_MESSAGE_CONTENT", "messageId", id, "delta", content));
        }
        result.add(Map.of("type", "TEXT_MESSAGE_END", "messageId", id, "metadata", Map.of(NAMESPACE, reply)));
        result.add(terminal);
        return List.copyOf(result);
    }

    public static Map<String, Object> started(Long thread, String run, Object receipt) {
        return Map.of("type", "RUN_STARTED", "threadId", thread.toString(), "runId", run,
                "metadata", Map.of(NAMESPACE, Map.of("accepted", receipt)));
    }

    public static Map<String, Object> finished(Long thread, String run, String outcome) {
        return Map.of("type", "RUN_FINISHED", "threadId", thread.toString(), "runId", run,
                "outcome", Map.of("type", outcome));
    }

    public static Map<String, Object> failed(String code) {
        return Map.of("type", "RUN_ERROR", "code", code, "message", "IM run ended: " + code);
    }

    private static String previewId(ImEventService.Event fact) {
        return "im-preview:" + fact.runId() + ":" + fact.invocationId() + ":" + fact.attemptNo();
    }

    public static Map<String, Object> heartbeat() {
        return Map.of("type", "CUSTOM", "name", "saasforge.im.heartbeat", "value", Map.of());
    }

    public static Map<String, Object> event(Long thread, ImEventService.Event fact) {
        var event = new LinkedHashMap<String, Object>();
        var metadata = new LinkedHashMap<String, Object>();
        metadata.put("kind", fact.kind());
        metadata.put("referenceId", fact.referenceId());
        metadata.put("runId", fact.runId());
        metadata.put("state", fact.state());
        metadata.put("sequence", fact.sequence());
        metadata.put("lifecycle", fact.lifecycle());
        metadata.put("invocationId", fact.invocationId());
        metadata.put("attemptNo", fact.attemptNo());
        metadata.put("occurredAt", fact.occurredAt());
        metadata.put("bodyExpiresAt", fact.bodyExpiresAt());
        metadata.put("ttftMillis", fact.ttftMillis());
        metadata.put("authority", fact.authority());
        boolean textEvent = switch (fact.kind()) {
            case "STREAM_STARTED" -> "ACTIVE".equals(fact.lifecycle()) || "VALIDATED".equals(fact.lifecycle());
            case "STREAM_DELTA" -> fact.text() != null && !fact.text().isEmpty();
            case "STREAM_VALIDATED" -> "VALIDATED".equals(fact.lifecycle());
            default -> false;
        };
        if (textEvent) {
            event.put("messageId", previewId(fact));
            switch (fact.kind()) {
                case "STREAM_STARTED" -> {
                    event.put("type", "TEXT_MESSAGE_START");
                    event.put("role", "assistant");
                }
                case "STREAM_DELTA" -> {
                    event.put("type", "TEXT_MESSAGE_CONTENT");
                    event.put("delta", fact.text());
                }
                default -> event.put("type", "TEXT_MESSAGE_END");
            }
        } else if ("RUN_TERMINAL".equals(fact.kind())) {
            event.putAll(switch (fact.state()) {
                case "SUCCEEDED" -> finished(thread, fact.runId().toString(), "success");
                case "CANCELLED" -> finished(thread, fact.runId().toString(), "cancelled");
                default -> failed(fact.state());
            });
        } else {
            event.put("type", "CUSTOM");
            event.put("name", "saasforge.im." + fact.kind().toLowerCase(Locale.ROOT));
            event.put("value", Map.of());
        }
        event.put("timestamp", LongNode.valueOf(fact.occurredAt().toEpochMilli()));
        event.put("metadata", Map.of(NAMESPACE, metadata));
        return event;
    }
}
