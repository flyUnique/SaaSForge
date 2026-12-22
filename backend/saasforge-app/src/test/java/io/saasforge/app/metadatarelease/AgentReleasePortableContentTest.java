package io.saasforge.app.metadatarelease;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.agent.application.definition.AgentReleaseInstallationService;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.core.definition.AgentReleaseContent;
import io.saasforge.app.metadatarelease.adapter.AgentReleasePortableContent;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.metadatarelease.core.model.PortableAttachment;
import io.saasforge.metadatarelease.core.model.TargetFileReference;
import java.util.Map;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentReleasePortableContentTest {
    private final NativeMetadataOwner owner = new NativeMetadataOwner(MetadataScope.APP, 2L, null);
    private static BindingValue model(String code) { return new BindingValue.CodeReference(BindingValue.Kind.MODEL_PROFILE, new NativeMetadataOwner(MetadataScope.GLOBAL, null, null), code, "a".repeat(64)); }
    @Test void completeTargetBodyIsIndependentOfUnmaterializedDependencyIds() {
        var source = AgentReleaseOwnedApplicationPostgresTest.definition();
        var initial = AgentReleasePortableContent.from(source, Map.of(), Map.of(), null);
        var ref = new io.saasforge.metadatarelease.core.model.ArtifactRef(new io.saasforge.metadatarelease.core.model.ArtifactKey("AGENT_SKILL_RELEASE", "APP", "source", null, "dependency"), "origin", "3", "b".repeat(64));
        var portable = new AgentReleasePortableContent(initial.code(), initial.name(), initial.description(), initial.content(), List.of(), List.of(ref));
        var bindings = Map.<String, BindingValue>of("agent.release.model", model("planner-safe"));
        assertThat(portable.toContent(bindings, Map.of(), owner)).isEqualTo(source.content());
        assertThatThrownBy(() -> portable.toDefinition(bindings, Map.of(), Map.of(), Map.of(), owner)).isInstanceOf(IllegalArgumentException.class);
        assertThat(portable.dependencies()).containsExactly(ref);
    }
    @Test void everyFrozenReleaseFieldRoundTripsWithATargetModelInsteadOfASourceProfileCode() {
        var source = AgentReleaseOwnedApplicationPostgresTest.definition();
        var portable = AgentReleasePortableContent.from(source, Map.of(), Map.of(), null);
        var encoded = AgentReleasePortableContent.encode(portable);
        assertThat(encoded).doesNotContain("planner-safe", "knowledgePolicy", "memoryPolicy").contains("0.123456789123456789");
        assertThat(AgentReleasePortableContent.decode(encoded)).isEqualTo(portable);
        assertThat(portable.toDefinition(Map.of("agent.release.model", model("planner-safe")), Map.of(), Map.of(), Map.of(), owner)).isEqualTo(source);
        assertThatThrownBy(() -> portable.toDefinition(Map.of(), Map.of(), Map.of(), Map.of(), owner)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void avatarUsesQualifiedTargetReferenceWithoutCopyingSourceIdentity() throws Exception {
        var source = AgentReleaseOwnedApplicationPostgresTest.definition(); var mapper = AgentCanonicalJson.nativeMapper();
        var tree = (tools.jackson.databind.node.ObjectNode) mapper.valueToTree(source.content());
        ((tools.jackson.databind.node.ObjectNode) tree.get("conversationExperience")).put("avatarFileId", 9007199254740993L);
        var nativeContent = mapper.treeToValue(tree, AgentReleaseContent.class);
        var definition = new AgentReleaseInstallationService.Definition(source.code(), source.name(), source.description(), nativeContent, source.capabilities(), source.skills());
        var portable = AgentReleasePortableContent.from(definition, Map.of(), Map.of(), "agent.release.avatar");
        assertThat(AgentReleasePortableContent.encode(portable)).doesNotContain("9007199254740993", "knowledgePolicy", "memoryPolicy");
        var bindings = Map.<String, BindingValue>of("agent.release.model", model("target-model"));
        var attachment = new PortableAttachment("agent.release.avatar", "AGENT_AVATAR", "avatar.png", "image/png", 12, "b".repeat(64));
        var files = Map.of("agent.release.avatar", new TargetFileReference(9007199254740995L, "target-avatar", 1L, 2L, attachment));
        var unsafeAttachment = new PortableAttachment("agent.release.avatar", "AGENT_AVATAR", "avatar.svg", "image/svg+xml", 12, "b".repeat(64));
        assertThatThrownBy(() -> portable.toContent(bindings, Map.of("agent.release.avatar",
                new TargetFileReference(9007199254740995L, "target-avatar", 1L, 2L, unsafeAttachment)), owner))
                .isInstanceOf(IllegalArgumentException.class);
        var target = portable.toDefinition(bindings, files, Map.of(), Map.of(), owner);
        assertThat(target.content().conversationExperience().avatarFileId()).isEqualTo(9007199254740995L);
        assertThat(target.content().modelParameterOverrides()).isEqualTo(source.content().modelParameterOverrides());
        assertThatThrownBy(() -> portable.toDefinition(bindings, Map.of(), Map.of(), Map.of(), owner)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> portable.toDefinition(bindings, Map.of("agent.release.avatar", new TargetFileReference(9007199254740995L, "target-avatar", 1L, 3L, attachment)), Map.of(), Map.of(), owner))
                .isInstanceOf(IllegalArgumentException.class);
    }
    @Test void currentFieldsAndTypedBindingsCannotBeOmittedOrChanged() throws Exception {
        var portable = AgentReleasePortableContent.from(AgentReleaseOwnedApplicationPostgresTest.definition(), Map.of(), Map.of(), null);
        var mapper = AgentCanonicalJson.nativeMapper(); var tree = (tools.jackson.databind.node.ObjectNode) mapper.readTree(AgentReleasePortableContent.encode(portable));
        ((tools.jackson.databind.node.ObjectNode) tree.get("content")).remove("modelParameterOverrides");
        assertThatThrownBy(() -> AgentReleasePortableContent.decode(tree.toString())).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> portable.toDefinition(Map.of("agent.release.model", new BindingValue.CodeReference(BindingValue.Kind.CODE_EXECUTOR,
                new NativeMetadataOwner(MetadataScope.GLOBAL, null, null), "target", "a".repeat(64))), Map.of(), Map.of(), Map.of(), owner)).isInstanceOf(IllegalArgumentException.class);
    }
}
