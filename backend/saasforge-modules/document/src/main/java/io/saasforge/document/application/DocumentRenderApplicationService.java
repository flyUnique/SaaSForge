package io.saasforge.document.application;

import io.saasforge.document.domain.DocumentTemplateView;
import io.saasforge.document.domain.DocumentTemplateMappingView;
import io.saasforge.document.domain.DocumentTemplateType;
import io.saasforge.document.port.DocumentTemplateRenderer;
import io.saasforge.document.port.DocumentTemplateSourcePort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.function.Supplier;

public class DocumentRenderApplicationService {

    private static final Logger log = LoggerFactory.getLogger(DocumentRenderApplicationService.class);

    private final DocumentTemplateMappingResolver mappingResolver;
    private final DocumentFieldMappingService fieldMappingService;
    private final DocumentTemplateSourcePort templateSource;
    private final Map<DocumentTemplateType, DocumentTemplateRenderer> renderers;

    public DocumentRenderApplicationService(
            DocumentTemplateMappingResolver mappingResolver,
            DocumentFieldMappingService fieldMappingService,
            DocumentTemplateSourcePort templateSource,
            Collection<DocumentTemplateRenderer> renderers
    ) {
        this.mappingResolver = Objects.requireNonNull(mappingResolver, "mappingResolver must not be null");
        this.fieldMappingService = Objects.requireNonNull(fieldMappingService, "fieldMappingService must not be null");
        this.templateSource = Objects.requireNonNull(templateSource, "templateSource must not be null");
        this.renderers = indexRenderers(renderers);
    }

    public GeneratedDocument render(GenerateDocumentCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        Objects.requireNonNull(command.appId(), "appId must not be null");
        requireText(command.templateCode(), "templateCode must not be blank");
        requireText(command.templateVersion(), "templateVersion must not be blank");
        ResolvedTemplateAndFields resolved = resolve(command);
        return renderResolved(
                resolved.template(),
                resolved.mappingCode(),
                resolved.fields(),
                resolved.requiredFields()
        );
    }

    public GeneratedDocument renderResolved(
            DocumentTemplateView template,
            DocumentTemplateMappingView mapping,
            Map<String, Object> businessData
    ) {
        Objects.requireNonNull(template, "template must not be null");
        Objects.requireNonNull(mapping, "mapping must not be null");
        businessData = immutableBusinessData(businessData);
        DocumentFieldMappingResult mappingResult = fieldMappingService.map(mapping.definition(), businessData);
        return renderResolved(
                template,
                mapping.mappingCode(),
                mappingResult.fields(),
                mappingResult.requiredFields()
        );
    }

    public GeneratedDocument renderResolved(
            DocumentTemplateView template,
            String mappingCode,
            Map<String, String> fields,
            Set<String> requiredFields
    ) {
        return renderContent(template, mappingCode, fields, requiredFields, () -> templateSource.load(template));
    }

    /** Shared native mapping/rendering with an already authorized exact source; no storage fallback. */
    public GeneratedDocument renderResolvedWithSource(DocumentTemplateView template, DocumentTemplateMappingView mapping, Map<String, Object> businessData, byte[] source) {
        Objects.requireNonNull(template); Objects.requireNonNull(mapping); Objects.requireNonNull(source);
        if (!mapping.appId().equals(template.appId()) || !mapping.templateId().equals(template.id())
                || source.length > io.saasforge.document.domain.DocumentTemplateFileLimits.MAXIMUM_SOURCE_BYTES
                || !io.saasforge.common.crypto.Sha256Digests.bytes(source).equals(template.checksumSha256()))
            throw new IllegalArgumentException("Exact native document mapping and source required");
        var result = fieldMappingService.map(mapping.definition(), immutableBusinessData(businessData));
        byte[] immutableSource = source.clone();
        return renderContent(template, mapping.mappingCode(), result.fields(), result.requiredFields(), () -> immutableSource);
    }

    private GeneratedDocument renderContent(DocumentTemplateView template, String mappingCode, Map<String, String> fields,
            Set<String> requiredFields, Supplier<byte[]> source) {
        Objects.requireNonNull(template, "template must not be null");
        fields = Map.copyOf(Objects.requireNonNull(fields, "fields must not be null"));
        requiredFields = Set.copyOf(Objects.requireNonNull(requiredFields, "requiredFields must not be null"));
        validateRequired(fields, requiredFields);
        DocumentTemplateRenderer renderer = renderer(template.templateType());
        long startedNanos = System.nanoTime();
        byte[] templateBytes = source.get();
        byte[] content = renderer.render(template, templateBytes, fields);
        log.info(
                "documentRendered appId={} templateCode={} templateVersion={} templateType={} mappingCode={} fieldCount={} outputBytes={} durationMs={}",
                template.appId(),
                template.templateCode(),
                template.templateVersion(),
                template.templateType(),
                mappingCode,
                fields.size(),
                content.length,
                durationMs(startedNanos)
        );
        return new GeneratedDocument(
                filename(template),
                template.contentType(),
                template.templateType(),
                template.templateCode(),
                template.templateVersion(),
                mappingCode,
                content
        );
    }

    private ResolvedTemplateAndFields resolve(GenerateDocumentCommand command) {
        if (!command.businessData().isEmpty()) {
            requireText(command.mappingCode(), "mappingCode must not be blank");
            DocumentTemplateMappingSelection selection = mappingResolver.resolve(
                    command.appId(),
                    command.templateCode(),
                    command.templateVersion(),
                    command.mappingCode()
            );
            DocumentFieldMappingResult mappingResult = fieldMappingService.map(
                    selection.mapping().definition(),
                    command.businessData()
            );
            return new ResolvedTemplateAndFields(
                    selection.template(),
                    command.mappingCode(),
                    mappingResult.fields(),
                    mappingResult.requiredFields()
            );
        }
        DocumentTemplateView template = mappingResolver.resolveTemplate(
                command.appId(),
                command.templateCode(),
                command.templateVersion()
        );
        return new ResolvedTemplateAndFields(
                template,
                command.mappingCode(),
                command.fields(),
                command.requiredFields()
        );
    }

    private DocumentTemplateRenderer renderer(DocumentTemplateType templateType) {
        DocumentTemplateRenderer renderer = renderers.get(templateType);
        if (renderer == null) {
            throw new IllegalArgumentException("document renderer not configured: " + templateType);
        }
        return renderer;
    }

    private static Map<DocumentTemplateType, DocumentTemplateRenderer> indexRenderers(
            Collection<DocumentTemplateRenderer> renderers
    ) {
        Objects.requireNonNull(renderers, "renderers must not be null");
        Map<DocumentTemplateType, DocumentTemplateRenderer> indexed = new EnumMap<>(DocumentTemplateType.class);
        for (DocumentTemplateRenderer renderer : renderers) {
            DocumentTemplateRenderer previous = indexed.put(renderer.templateType(), renderer);
            if (previous != null) {
                throw new IllegalArgumentException("duplicate document renderer: " + renderer.templateType());
            }
        }
        return Map.copyOf(indexed);
    }

    private static String filename(DocumentTemplateView template) {
        String extension = switch (template.templateType()) {
            case PDF_ACROFORM -> ".pdf";
            case DOCX_TEXT -> ".docx";
        };
        return template.templateCode() + "-" + template.templateVersion() + extension;
    }

    private static void validateRequired(Map<String, String> fields, Set<String> requiredFields) {
        if (requiredFields == null || requiredFields.isEmpty()) {
            return;
        }
        String missing = requiredFields.stream()
                .filter(name -> {
                    String value = fields.get(name);
                    return value == null || value.isBlank();
                })
                .sorted()
                .collect(Collectors.joining(", "));
        if (!missing.isBlank()) {
            throw new IllegalArgumentException("missing required document fields: " + missing);
        }
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }

    private static long durationMs(long startedNanos) {
        return (System.nanoTime() - startedNanos) / 1_000_000L;
    }

    private static Map<String, Object> immutableBusinessData(Map<String, Object> businessData) {
        return Collections.unmodifiableMap(
                new LinkedHashMap<>(Objects.requireNonNull(businessData, "businessData must not be null"))
        );
    }

    private record ResolvedTemplateAndFields(
            DocumentTemplateView template,
            String mappingCode,
            Map<String, String> fields,
            Set<String> requiredFields
    ) {
    }
}
