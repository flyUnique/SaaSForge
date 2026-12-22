package io.saasforge.metadatarelease.core;

import tools.jackson.databind.node.StringNode;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PortableContentReferencesTest {
    @Test void completeNativeReferenceObjectsCannotLeakSourceIdentityOrAcceptScalarTargets() {
        var slot = new PortableContentReferences.Slot("recipient", "config", "/recipients/0", PortableContentReferences.Kind.BINDING,
                PortableContentReferences.ValueType.OBJECT);
        var portable = PortableContentReferences.detach("{\"config\":\"{\\\"recipients\\\":[{\\\"recipientId\\\":\\\"SOURCE_ID\\\",\\\"addressHash\\\":\\\"SOURCE_HASH\\\"}],\\\"required\\\":true}\"}",
                Set.of("config"), List.of(slot));
        assertThat(portable.contentJson()).doesNotContain("SOURCE_ID", "SOURCE_HASH").contains("required");
        var target = new tools.jackson.databind.json.JsonMapper().createObjectNode().put("recipientId", "TARGET_ID");
        assertThat(PortableContentReferences.attach(portable, Map.of("recipient", target))).contains("TARGET_ID", "required");
        assertThatThrownBy(() -> PortableContentReferences.attach(portable, Map.of("recipient", StringNode.valueOf("TARGET_ID"))))
                .isInstanceOf(IllegalArgumentException.class);
    }
    @Test void embeddedJsonFieldNamesHaveStableCanonicalOrderAcrossProcessHashSeeds() {
        var portable = PortableContentReferences.detach("{\"zeta\":\"{}\",\"alpha\":\"{}\"}",
                new java.util.LinkedHashSet<>(List.of("zeta", "alpha")), List.of());
        assertThat(new java.util.ArrayList<>(portable.jsonFields())).containsExactly("alpha", "zeta");
    }
    @Test void aSharedLogicalKeyCannotMixReferenceContractsAndPortableHolesAreValidatedOnRead() {
        var attachment = new PortableContentReferences.Slot("same", "fileCode", "", PortableContentReferences.Kind.ATTACHMENT,
                PortableContentReferences.ValueType.TEXT);
        var binding = new PortableContentReferences.Slot("same", "provider", "", PortableContentReferences.Kind.BINDING,
                PortableContentReferences.ValueType.TEXT);
        assertThatThrownBy(() -> PortableContentReferences.detach("{\"fileCode\":\"source\",\"provider\":\"source\"}", Set.of(), List.of(attachment, binding)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PortableContentReferences.Detached(1, "{\"fileCode\":\"source\"}", Set.of(), List.of(attachment)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PortableContentReferences.Detached(1, "{\"fileCode\":null}", Set.of("missing"), List.of(attachment)))
                .isInstanceOf(IllegalArgumentException.class);
    }
    @Test void repeatedDeclaredReferencesAndEscapedObjectKeysAreReplacedWithoutDroppingAuthoredFields() {
        var slots = List.of(new PortableContentReferences.Slot("same", "config", "/a~1b", PortableContentReferences.Kind.BINDING,
                        PortableContentReferences.ValueType.TEXT),
                new PortableContentReferences.Slot("same", "config", "/c~0d/0", PortableContentReferences.Kind.BINDING,
                        PortableContentReferences.ValueType.TEXT));
        var portable = PortableContentReferences.detach("{\"config\":\"{\\\"a/b\\\":\\\"source\\\",\\\"c~d\\\":[\\\"source\\\"],\\\"other\\\":42}\"}", Set.of("config"), slots);
        assertThat(PortableContentReferences.attach(portable, Map.of("same", StringNode.valueOf("target"))))
                .contains("a/b", "c~d", "target", "42").doesNotContain("source");
    }
    @Test void sourceFileAndEnvironmentValuesAreRemovedAndTargetValuesPreserveAllOtherContent() {
        var source = "{\"bodyTemplate\":\"Full authored body\",\"providerTemplateId\":\"SOURCE_PROVIDER\",\"configPayload\":\"{\\\"email\\\":{\\\"attachments\\\":[{\\\"source\\\":\\\"STATIC_FILE\\\",\\\"fileCode\\\":\\\"SOURCE_FILE\\\",\\\"required\\\":false}]}}\"}";
        var slots = List.of(new PortableContentReferences.Slot("provider", "providerTemplateId", "", PortableContentReferences.Kind.BINDING,
                        PortableContentReferences.ValueType.TEXT),
                new PortableContentReferences.Slot("guide", "configPayload", "/email/attachments/0/fileCode", PortableContentReferences.Kind.ATTACHMENT,
                        PortableContentReferences.ValueType.TEXT));
        var portable = PortableContentReferences.detach(source, Set.of("configPayload"), slots);
        assertThat(portable.contentJson()).doesNotContain("SOURCE_PROVIDER", "SOURCE_FILE").contains("Full authored body");
        var target = PortableContentReferences.attach(portable, Map.of("provider", StringNode.valueOf("TARGET_PROVIDER"), "guide", StringNode.valueOf("TARGET_FILE")));
        assertThat(target).contains("TARGET_PROVIDER", "TARGET_FILE", "Full authored body", "required").doesNotContain("SOURCE_PROVIDER", "SOURCE_FILE");
        assertThatThrownBy(() -> PortableContentReferences.attach(portable, Map.of("provider", StringNode.valueOf("TARGET_PROVIDER"))))
                .isInstanceOf(IllegalArgumentException.class);
    }
    @Test void internalIdsRemainStringsAndMalformedOrOverlappingSlotsCannotSelectOtherContent() {
        var slot = new PortableContentReferences.Slot("user", "recipients", "/0/userId", PortableContentReferences.Kind.BINDING,
                PortableContentReferences.ValueType.INTERNAL_ID);
        var portable = PortableContentReferences.detach("{\"recipients\":\"[{\\\"userId\\\":\\\"9000000000000000001\\\"}]\"}", Set.of("recipients"), List.of(slot));
        assertThat(portable.contentJson()).doesNotContain("9000000000000000001");
        assertThat(PortableContentReferences.attach(portable, Map.of("user", StringNode.valueOf("9000000000000000002"))))
                .contains("9000000000000000002");
        assertThatThrownBy(() -> PortableContentReferences.attach(portable, Map.of("user", StringNode.valueOf("9223372036854775808"))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PortableContentReferences.detach("{\"recipients\":\"[]\"}", Set.of("recipients"), List.of(slot)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PortableContentReferences.detach("{\"recipients\":\"[{\\\"userId\\\":\\\"1\\\"}]\"}", Set.of("recipients"), List.of(slot, slot)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
