package io.saasforge.app.im;

import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.module.SimpleModule;
import io.saasforge.app.im.agent.ImApprovalBridge;
import io.saasforge.app.im.files.ImAttachmentDraftService;
import io.saasforge.app.im.stream.ImEventService;
import io.saasforge.app.im.web.ImApiService;
import io.saasforge.app.im.web.ImUiQueries;
import io.saasforge.agent.port.context.AgentOutputReferencePort;
import io.saasforge.app.web.config.WebDateTimeProperties;
import io.saasforge.app.web.config.WebJsonMapper;
import io.saasforge.im.application.ImFeedbackService;
import io.saasforge.im.application.ImMessageService;
import io.saasforge.im.core.ImConversation;
import io.saasforge.app.im.web.ImMemberView;
import io.saasforge.im.port.ImOperationalQueryPort;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import static org.assertj.core.api.Assertions.assertThat;

/** The same literal fixtures feed the browser HTTP/parser tests. Every field must survive the
 * real response record and the actual web serializer, including numeric-vs-string types. */
class ImClientWireFixturesTest {
    static Stream<Arguments> responses() {
        return Stream.of(
                Arguments.of("fixtures/availability", ImApiService.Availability.class),
                Arguments.of("fixtures/nativeChannel", ImUiQueries.NativeChannel.class),
                Arguments.of("fixtures/route", ImUiQueries.Route.class),
                Arguments.of("fixtures/user", ImUiQueries.UserChoice.class),
                Arguments.of("fixtures/channel", ImApiService.ChannelView.class),
                Arguments.of("fixtures/binding", ImUiQueries.Binding.class),
                Arguments.of("fixtures/conversation", ImConversation.class),
                Arguments.of("fixtures/member", ImMemberView.class),
                Arguments.of("fixtures/message", ImMessageService.View.class),
                Arguments.of("fixtures/acceptance", ImMessageService.Acceptance.class),
                Arguments.of("fixtures/humanAcceptance", ImMessageService.HumanAcceptance.class),
                Arguments.of("fixtures/dispatch", ImUiQueries.Dispatch.class),
                Arguments.of("fixtures/delivery", ImUiQueries.Delivery.class),
                Arguments.of("fixtures/draft", ImAttachmentDraftService.Draft.class),
                Arguments.of("fixtures/discard", ImAttachmentDraftService.Discard.class),
                Arguments.of("fixtures/card", ImApprovalBridge.Card.class),
                Arguments.of("fixtures/citation", AgentOutputReferencePort.AgentOutputReference.class),
                Arguments.of("fixtures/feedback", ImFeedbackService.View.class),
                Arguments.of("fixtures/event", ImEventService.Event.class),
                Arguments.of("fixtures/operations", ImOperationalQueryPort.ConversationOverview.class),
                Arguments.of("fixtures/diagnostics", ImOperationalQueryPort.MessageDiagnostics.class),
                Arguments.of("preview", io.saasforge.agent.application.approval.AgentApprovalPreview.class),
                Arguments.of("decisionResult", io.saasforge.agent.application.query.AgentGovernanceViews.ApprovalDecisionResult.class));
    }

    @ParameterizedTest
    @MethodSource("responses")
    void actualResponseRecordSerializesExactlyLikeSharedBrowserFixture(String fixture, Class<?> responseType) throws Exception {
        // Only the fixture reader accepts the configured web display time, never the general app mapper.
        var time = new SimpleModule();
        time.addDeserializer(Instant.class, new ValueDeserializer<>() {
            @Override public Instant deserialize(JsonParser parser, DeserializationContext context) throws tools.jackson.core.JacksonException {
                return LocalDateTime.parse(parser.getText(), DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
                        .atZone(ZoneId.of("Asia/Shanghai")).toInstant();
            }
        });
        var reader = new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().addModule(time).build();
        JsonNode expected = reader.readTree(Path.of("../../packages/platform-console/src/entities/im/wire-fixtures.json").toFile()).at("/" + fixture);
        assertThat(expected.isMissingNode()).isFalse();
        Object response = reader.treeToValue(expected, responseType);
        var web = WebJsonMapper.copyOf(new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build(), new WebDateTimeProperties());
        assertThat(reader.readTree(web.writeValueAsString(response))).isEqualTo(expected);
    }
}
