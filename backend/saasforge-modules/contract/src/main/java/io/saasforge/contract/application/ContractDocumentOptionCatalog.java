package io.saasforge.contract.application;

import io.saasforge.document.domain.DocumentTemplateView;
import io.saasforge.document.domain.DocumentTemplateMappingView;
import io.saasforge.document.domain.DocumentTemplateMappingDefinition;

import java.util.List;

public record ContractDocumentOptionCatalog(List<DocumentOption> documents) {
    public ContractDocumentOptionCatalog {
        documents = List.copyOf(documents);
    }

    public record DocumentOption(
            Long documentTemplateId,
            Long documentRevisionId,
            String templateCode,
            String templateVersion,
            String templateName,
            String templateType,
            List<String> placeholders,
            List<MappingOption> mappings
    ) {
        public DocumentOption {
            placeholders = List.copyOf(placeholders == null ? List.of() : placeholders);
            mappings = List.copyOf(mappings);
        }

        static DocumentOption from(DocumentTemplateView template, Long documentRevisionId, List<? extends DocumentTemplateMappingView> mappings) {
            return from(template, documentRevisionId, List.of(), mappings);
        }

        static DocumentOption from(
                DocumentTemplateView template,
                Long documentRevisionId,
                List<String> placeholders,
                List<? extends DocumentTemplateMappingView> mappings
        ) {
            return new DocumentOption(
                    template.id(),
                    documentRevisionId,
                    template.templateCode(),
                    template.templateVersion(),
                    template.templateName(),
                    template.templateType().name(),
                    placeholders,
                    mappings.stream().map(MappingOption::from).toList()
            );
        }
    }

    public record MappingOption(
            Long documentMappingId,
            String mappingCode,
            String mappingName,
            DocumentTemplateMappingDefinition definition
    ) {
        public MappingOption(Long documentMappingId, String mappingCode, String mappingName) {
            this(documentMappingId, mappingCode, mappingName, null);
        }

        static MappingOption from(DocumentTemplateMappingView mapping) {
            return new MappingOption(
                    mapping.id(),
                    mapping.mappingCode(),
                    mapping.mappingName(),
                    mapping.definition()
            );
        }
    }
}
