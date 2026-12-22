package io.saasforge.document.application;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.document.domain.DocumentTemplateDefinition;
import io.saasforge.document.domain.DocumentTemplateIdentity;
import io.saasforge.document.domain.DocumentTemplateMappingDefinition;
import io.saasforge.document.domain.DocumentTemplateMappingStatus;
import io.saasforge.document.domain.DocumentTemplateSource;
import io.saasforge.document.domain.DocumentTemplateStatus;
import io.saasforge.document.domain.DocumentTemplateType;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Pure content/identity contract; positive fixture IDs do not claim native persistence or preview qualification. */
class DocumentTemplateDefinitionTest {
    private final DocumentTemplateContentCodec codec = new DocumentTemplateContentCodec(new tools.jackson.databind.json.JsonMapper());

    @Test void compoundNativeIdentityRoundTripsWithoutAmbiguousSeparatorsOrScopeIds() {
        var first = new DocumentTemplateIdentity("doc:v1;", "release:2;");
        assertThat(DocumentTemplateIdentity.parseResourceCode(first.resourceCode())).isEqualTo(first);
        assertThat(first.resourceCode()).isNotEqualTo(new DocumentTemplateIdentity("doc", "v1;release:2;").resourceCode());
        assertThatThrownBy(() -> DocumentTemplateIdentity.parseResourceCode("01:a1:b;")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DocumentTemplateIdentity.parseResourceCode(first.resourceCode() + "extra")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void completeNativeRewriteRetainsEveryMappingStatusAndRequiresAnExactUniqueIdentitySet() {
        var definition = definition(Map.of("layout", Map.of("enabled", true)));
        var content = definition.withNativeIdentities(2L, 22L, 7L, Map.of("active", 31L, "draft", 32L, "retired", 33L));
        assertThat(content.template().id()).isEqualTo(22L);
        assertThat(content.template().appId()).isEqualTo(2L);
        assertThat(content.template().versionNo()).isEqualTo(7L);
        assertThat(content.mappings()).extracting(mapping -> mapping.status())
                .containsExactly(DocumentTemplateMappingStatus.ACTIVE, DocumentTemplateMappingStatus.DRAFT, DocumentTemplateMappingStatus.RETIRED);
        assertThat(content.mappings()).allSatisfy(mapping -> {
            assertThat(mapping.appId()).isEqualTo(2L); assertThat(mapping.templateId()).isEqualTo(22L);
        });
        assertThatThrownBy(() -> definition.withNativeIdentities(2L, 22L, 7L, Map.of("active", 31L)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> definition.withNativeIdentities(2L, 22L, 7L, Map.of("active", 31L, "draft", 31L, "retired", 33L)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void rewrittenNativeIdentifiersMustFitTheIndependentCompleteSnapshotBudget() {
        var baseline = definition(Map.of("padding", "")).withNativeIdentities(1L, 2L, 0L, Map.of("active", 3L, "draft", 4L, "retired", 5L));
        int available = DocumentTemplateContentCodec.MAXIMUM_SNAPSHOT_BYTES - codec.encode(baseline).getBytes(StandardCharsets.UTF_8).length;
        var full = definition(Map.of("padding", "a".repeat(available)));
        assertThat(codec.encode(full.withNativeIdentities(1L, 2L, 0L, Map.of("active", 3L, "draft", 4L, "retired", 5L)))
                .getBytes(StandardCharsets.UTF_8)).hasSize(DocumentTemplateContentCodec.MAXIMUM_SNAPSHOT_BYTES);
        assertThatThrownBy(() -> codec.encode(full.withNativeIdentities(Long.MAX_VALUE, Long.MAX_VALUE - 1, 9L,
                Map.of("active", Long.MAX_VALUE - 2, "draft", Long.MAX_VALUE - 3, "retired", Long.MAX_VALUE - 4))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("256 KiB");
    }

    private static DocumentTemplateDefinition definition(Map<String, Object> configuration) {
        return new DocumentTemplateDefinition(new DocumentTemplateIdentity("doc", "v1"), "Name", DocumentTemplateType.PDF_ACROFORM,
                DocumentTemplateSource.fileAsset(3L, "FILE_1"), "application/pdf", "a".repeat(64), DocumentTemplateStatus.ACTIVE, configuration,
                List.of(mapping("active", DocumentTemplateMappingStatus.ACTIVE), mapping("draft", DocumentTemplateMappingStatus.DRAFT),
                        mapping("retired", DocumentTemplateMappingStatus.RETIRED)));
    }
    private static DocumentTemplateDefinition.Mapping mapping(String code, DocumentTemplateMappingStatus status) {
        return new DocumentTemplateDefinition.Mapping(code, code, status, new DocumentTemplateMappingDefinition(List.of()));
    }
}
