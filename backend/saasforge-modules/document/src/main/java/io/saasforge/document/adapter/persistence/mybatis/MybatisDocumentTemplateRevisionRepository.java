package io.saasforge.document.adapter.persistence.mybatis;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.document.domain.DocumentTemplateRevision;
import io.saasforge.document.port.DocumentTemplateRevisionRepository;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

public final class MybatisDocumentTemplateRevisionRepository implements DocumentTemplateRevisionRepository {
    private final DocumentTemplateRevisionMapper mapper;
    private final io.saasforge.cache.adapter.metadata.NativeMetadataContentCache contentCache;
    public MybatisDocumentTemplateRevisionRepository(DocumentTemplateRevisionMapper mapper) { this(mapper, null); }
    public MybatisDocumentTemplateRevisionRepository(DocumentTemplateRevisionMapper mapper,
            io.saasforge.cache.adapter.metadata.NativeMetadataContentCache contentCache) {
        this.mapper = java.util.Objects.requireNonNull(mapper); this.contentCache = contentCache;
    }
    private DocumentTemplateRevision read(Long app, java.util.function.Supplier<DocumentTemplateRevision> original,
            java.util.function.Supplier<DocumentRevisionReadRow> descriptor) {
        if (contentCache == null) return original.get();
        var row = contentCache.read(DocumentRevisionContent.DEFINITION, io.saasforge.cache.core.CacheDataScope.app(app),
                () -> from(original.get()), descriptor, mapper::exactContent);
        return row == null ? null : row.toDomain();
    }
    private List<DocumentTemplateRevision> readAll(Long app, java.util.function.Supplier<List<DocumentTemplateRevision>> original,
            java.util.function.Supplier<List<DocumentRevisionReadRow>> descriptors) {
        if (contentCache == null) return original.get();
        return contentCache.readAll(DocumentRevisionContent.DEFINITION, io.saasforge.cache.core.CacheDataScope.app(app),
                () -> original.get().stream().map(DocumentRevisionReadRow::from).toList(), descriptors, mapper::exactContent)
                .stream().map(DocumentRevisionReadRow::toDomain).toList();
    }
    private static DocumentRevisionReadRow from(DocumentTemplateRevision revision) {
        return revision == null ? null : DocumentRevisionReadRow.from(revision);
    }
    @Override public Optional<Head> head(Long app, Long template) { requireScope(app, template); return Optional.ofNullable(mapper.head(app, template)); }
    @Override public Optional<Head> lock(Long app, Long template) { requireWrite(); requireScope(app, template); return Optional.ofNullable(mapper.lock(app, template)); }
    @Override public Optional<DocumentTemplateRevision> find(Long app, Long template, Long id) { requireScope(app, template); return Optional.ofNullable(read(app, () -> mapper.find(app, template, id), () -> mapper.findDescriptor(app, template, id))); }
    @Override public List<DocumentTemplateRevision> list(Long app, Long template, int offset, int limit) {
        requireScope(app, template);
        if (offset < 0 || limit < 1 || limit > 100) throw new IllegalArgumentException("Bounded revision page required");
        return readAll(app, () -> mapper.list(app, template, offset, limit), () -> mapper.listDescriptor(app, template, offset, limit));
    }
    @Override public long count(Long app, Long template) { requireScope(app, template); return mapper.count(app, template); }
    @Override public Optional<DocumentTemplateRevision> published(Long app, Long template) { requireScope(app, template); return Optional.ofNullable(read(app, () -> mapper.published(app, template), () -> mapper.publishedDescriptor(app, template))); }
    @Override public Optional<DocumentTemplateRevision> publishedByKey(Long app, String code, String version) {
        requireApp(app);
        if (code == null || code.isBlank() || version == null || version.isBlank()) throw new IllegalArgumentException("Template code and version required");
        return Optional.ofNullable(read(app, () -> mapper.publishedByKey(app, code, version), () -> mapper.publishedByKeyDescriptor(app, code, version)));
    }
    @Override public Optional<DocumentTemplateRevision> findPublishedRevision(Long app, Long template, Long revision) { requireScope(app, template); return Optional.ofNullable(read(app, () -> mapper.findPublishedRevision(app, template, revision), () -> mapper.findPublishedRevisionDescriptor(app, template, revision))); }
    @Override public List<DocumentTemplateRevision> listPublished(Long app) { requireApp(app); return readAll(app, () -> mapper.listPublished(app), () -> mapper.listPublishedDescriptor(app)); }
    @Override public Optional<DocumentTemplateRevision> findPublishedSource(Long app, Long template, Long tenant, String code) {
        requireScope(app, template);
        if (tenant == null || tenant <= 0 || code == null || code.isBlank()) throw new IllegalArgumentException("Exact native source scope required");
        return Optional.ofNullable(read(app, () -> mapper.findPublishedSource(app, template, tenant, code), () -> mapper.findPublishedSourceDescriptor(app, template, tenant, code)));
    }
    @Override public void append(DocumentTemplateRevision revision, long expected) {
        requireWrite();
        if (!"SYS_USER".equals(revision.changedByType())) throw new IllegalArgumentException("Only trusted SYS_USER may edit document content");
        if (mapper.advance(revision, expected) != 1) throw conflict();
        mapper.insert(revision);
    }
    @Override public void publish(Long app, Long template, Long revision, long expected, Long actor, Instant at) {
        requireWrite(); requireScope(app, template);
        if (actor == null || actor <= 0 || at == null) throw new IllegalArgumentException("Trusted publication actor and time required");
        if (mapper.publish(app, template, revision, expected, actor, at) != 1) throw conflict();
        if (mapper.appendAction(MybatisPlusIdGenerator.nextId(), app, template, revision, actor, at) != 1) throw new IllegalStateException("Publication action missing");
    }
    private static void requireScope(Long app, Long template) {
        requireApp(app);
        if (template == null || template <= 0) throw new IllegalArgumentException("Positive template required");
    }
    private static void requireApp(Long app) { if (app == null || app <= 0) throw new IllegalArgumentException("Positive App required"); }
    private static void requireWrite() {
        if (!TransactionSynchronizationManager.isActualTransactionActive() || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            throw new IllegalStateException("Document publication requires a caller-owned write transaction");
        }
    }
    private static ApplicationException conflict() { return new ApplicationException(ErrorType.CONFLICT, "DOCUMENT_PUBLICATION_CONFLICT", "Document content changed"); }
}
