package io.saasforge.document.application;

import io.saasforge.document.domain.DocumentTemplateView;
import io.saasforge.document.port.DocumentTemplateSourcePort;
import io.saasforge.document.port.DocumentTemplateVariableExtractor;
import io.saasforge.document.port.PublishedDocumentVariableSource;
import io.saasforge.security.SecurityContext;

import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

public class DocumentTemplateVariableExtractionService {

    private final DocumentTemplateSourcePort templateSource;
    private final List<DocumentTemplateVariableExtractor> extractors;

    public DocumentTemplateVariableExtractionService(
            DocumentTemplateSourcePort templateSource,
            List<DocumentTemplateVariableExtractor> extractors
    ) {
        this.templateSource = Objects.requireNonNull(templateSource, "templateSource must not be null");
        this.extractors = List.copyOf(Objects.requireNonNull(extractors, "extractors must not be null"));
    }

    public List<String> extract(DocumentTemplateView template) {
        Objects.requireNonNull(template, "template must not be null");
        return extract(template, () -> templateSource.load(template));
    }

    public List<String> extractPublished(SecurityContext viewer, DocumentPublishedContentReader.Published published) {
        var template = published.content().template();
        return extract(template, () -> templateSource.loadPublishedVariables(
                new PublishedDocumentVariableSource(viewer, published.revisionId(), template)));
    }

    private List<String> extract(DocumentTemplateView template, Supplier<byte[]> source) {
        return extractors.stream()
                .filter(extractor -> extractor.supports(template.templateType()))
                .findFirst()
                .map(extractor -> extractor.extract(source.get()))
                .orElseGet(List::of);
    }
}
