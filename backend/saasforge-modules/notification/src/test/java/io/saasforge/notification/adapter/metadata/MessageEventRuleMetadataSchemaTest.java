package io.saasforge.notification.adapter.metadata;


import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MessageEventRuleMetadataSchemaTest {
    private final MessageEventRuleMetadataSchema schema = new MessageEventRuleMetadataSchema(new MetadataSnapshotCodec());
    private static final String CONTENT = """
            {"ruleCode":"fixture","ruleName":"完整规则","triggerKey":{"kind":"EVENT","code":"fixture.ready","schemaVersion":1,"outcome":null},
            "priority":0,"conditionPayload":"{}","recipientStrategy":"[]","templateBindings":"[]","contextEnrichments":"[]",
            "throttlePolicy":"{}","idempotencyPolicy":"{}","bizType":null,"bizId":null}
            """;

    @Test void runtimeDeclarationPreservesPrivateAndSharedRuleOwnershipWithoutPretendingExecution() {
        var support=schema.runtimeSupport();
        assertThat(support.scopes()).containsExactlyInAnyOrder(io.saasforge.metadata.MetadataScope.APP,io.saasforge.metadata.MetadataScope.TENANT);
        assertThat(support.selector()).isEqualTo(io.saasforge.metadatachange.core.MetadataRuntimeSupport.Selector.NON_EXECUTABLE);
        assertThat(support.genericFollowSupported()).isFalse();
    }
    @Test
    void rejectsNullOrCoercedPriorityInsteadOfCreatingDifferentNativeContent() {
        for (var raw : java.util.List.of("null", "\"1\"", "1.2", "true")) {
            assertThatThrownBy(() -> schema.encode(1, CONTENT.replace("\"priority\":0", "\"priority\":" + raw)))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void rejectsIncompleteNativeIdentityBeforePreparingPublication() {
        for (var source : java.util.List.of(CONTENT.replace("\"ruleCode\":\"fixture\"", "\"ruleCode\":null"),
                CONTENT.replace("\"ruleName\":\"完整规则\"", "\"ruleName\":\" \""),
                CONTENT.replace("\"ruleName\":\"完整规则\"", "\"ruleName\":\"" + "x".repeat(101) + "\""))) {
            assertThatThrownBy(() -> schema.encode(1, source)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void preservesNativeSignedPriorityWithoutInventingAPositiveOnlyContract() {
        assertThat(schema.content(schema.encode(1, CONTENT.replace("\"priority\":0", "\"priority\":-7"))).priority()).isEqualTo(-7);
    }

    @Test
    void versionTwoKeepsExplicitMqTargetInCompleteRuleContent() {
        String content = CONTENT.replace("\"bizId\":null", "\"bizId\":null,\"mqBindingCode\":\"notice-rocket-a-jobs\"");
        assertThatCode(() -> schema.encode(2, content)).doesNotThrowAnyException();
        var snapshot = schema.encode(2, content);
        var value = new tools.jackson.databind.json.JsonMapper().valueToTree(schema.content(snapshot));
        assertThat(value.path("mqBindingCode").asText()).isEqualTo("notice-rocket-a-jobs");
        assertThat(snapshot.schemaVersion()).isEqualTo(2);
    }

    @Test
    void versionTwoRequiresAnExplicitNullableChoiceWhileVersionOneStaysDefault() {
        String content = CONTENT.replace("\"bizId\":null", "\"bizId\":null,\"mqBindingCode\":null");
        assertThatCode(() -> schema.encode(2, content)).doesNotThrowAnyException();
        assertThatThrownBy(() -> schema.encode(2, CONTENT)).isInstanceOf(IllegalArgumentException.class);
        var old = schema.encode(1, CONTENT);
        assertThat(old.canonicalJson()).doesNotContain("mqBindingCode");
        assertThat(new tools.jackson.databind.json.JsonMapper().valueToTree(schema.content(old)).path("mqBindingCode").isNull()).isTrue();
        assertThatThrownBy(() -> schema.encode(1, content)).isInstanceOf(IllegalArgumentException.class);
    }
}
