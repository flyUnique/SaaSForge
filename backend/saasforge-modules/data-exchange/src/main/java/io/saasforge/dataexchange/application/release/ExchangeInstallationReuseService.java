package io.saasforge.dataexchange.application.release;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.dataexchange.application.common.ExchangePermissionCodes;
import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import io.saasforge.dataexchange.application.datasource.DataSourceConfigurationRevisionService;
import io.saasforge.dataexchange.application.port.DataSourceConfigurationRevision;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.ExchangeInstallationCandidateRepository;
import io.saasforge.dataexchange.application.port.ExchangeInstallationWorkbookSource;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.ExchangeSecretCipher;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.dataexchange.application.port.SecretContext;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.dataexchange.domain.common.ExchangeJsonCanonicalizer;
import io.saasforge.dataexchange.domain.common.ExchangeContentDigest;
import io.saasforge.dataexchange.domain.common.VersionAudit;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadata.installation.NativeMetadataSelection;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Objects;
import java.util.Optional;

/** Selects exact native versions before consumers are built; no author history or runtime state is written. */
public final class ExchangeInstallationReuseService {
    private final ExchangeDataSourceRepository sources;
    private final ExchangeQueryRepository queries;
    private final ExchangeTemplateRepository templates;
    private final ExchangeInstallationService exports;
    private final ExchangeInstallationCandidateRepository records;
    private final ExchangeInstallationValidationService validation;
    private final DataSourceConfigurationRevisionService configurations;
    private final ExchangeSecretCipher cipher;
    private final MetadataOwnerAuthorizationPort access;
    private final TransactionOperations transactions;
    private final ObjectMapper json = new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build();

    public ExchangeInstallationReuseService(ExchangeDataSourceRepository sources, ExchangeQueryRepository queries,
            ExchangeTemplateRepository templates, ExchangeInstallationService exports, ExchangeInstallationCandidateRepository records,
            ExchangeInstallationValidationService validation, DataSourceConfigurationRevisionService configurations,
            ExchangeSecretCipher cipher, MetadataOwnerAuthorizationPort access, TransactionOperations transactions) {
        this.sources = Objects.requireNonNull(sources);
        this.queries = Objects.requireNonNull(queries);
        this.templates = Objects.requireNonNull(templates);
        this.exports = Objects.requireNonNull(exports);
        this.records = Objects.requireNonNull(records);
        this.validation = Objects.requireNonNull(validation);
        this.configurations = Objects.requireNonNull(configurations);
        this.cipher = cipher;
        this.access = Objects.requireNonNull(access);
        this.transactions = Objects.requireNonNull(transactions);
    }

    public Optional<ExchangeReuseSelection> prepare(SecurityContext original, NativeMetadataOwner owner,
            NativeInstallationReference installation, String stepKey, ExchangeResourceType type, Object content,
            ExchangeCandidateBindings.DataSourceTarget source, ExchangeCandidateBindings.QueryTarget query,
            ExchangeInstallationWorkbookSource.Descriptor workbook, Long exactVersionId, io.saasforge.metadata.installation.NativeExecutionFence fence) {
        outside();
        authorize(original, owner, type);
        var portable = content(type, content);
        var parent = portable.path("parent");
        String code = parent.path("resourceCode").asText();
        boolean enabled = parent.path("enabled").asBoolean();
        var sourceKind = ExchangeConfigSource.valueOf(portable.path("source").asText());
        var existing = records.findReuse(owner, type, installation, original.tenantId(), stepKey);
        String input = input(content, source, query, workbook, exactVersionId);
        if (existing.isPresent()) {
            if (!existing.orElseThrow().input().inputJson().equals(input)) throw failure("RETRY_INPUT_CHANGED");
            return Optional.of(verify(original, existing.orElseThrow().ref(), fence));
        }
        var identity = identity(owner, type, code, exactVersionId);
        if (identity == null || identity.versionId() == null) return unavailable(sourceKind, exactVersionId);
        var ref = new ExchangeCandidateRef(owner, type, identity.resourceId(), identity.versionId(), installation, original.tenantId(), stepKey);
        var head = records.findHead(ref).orElseThrow(() -> failure("REUSE_TARGET_CHANGED"));
        if (head.enabled() != enabled) return unavailable(sourceKind, exactVersionId);
        var nativeSelection = new NativeMetadataSelection(owner, code, identity.versionId());
        Object actual = switch (type) {
            case DATA_SOURCE -> exports.exportDataSourceExact(original, nativeSelection);
            case QUERY -> exports.exportQueryExact(original, nativeSelection);
            case TEMPLATE -> exports.exportTemplateExact(original, nativeSelection);
        };
        if (!semantics(type, content).equals(semantics(type, actual))) return unavailable(sourceKind, exactVersionId);
        if (source != null && source.candidate() != null || query != null && query.candidate() != null)
            return unavailable(sourceKind, exactVersionId);
        if (type == ExchangeResourceType.QUERY && !validation.hasReusablePublishedQueryConfiguration(owner, ref.versionId()))
            return unavailable(sourceKind, exactVersionId);
        var selected = validation.preparePublishedSelection(original, owner, type, ref.resourceId(), ref.versionId(), consumerTenant(original, owner), enabled, fence);
        if (!matchesTargets(original, type, selected, source, query, workbook)) return unavailable(sourceKind, exactVersionId);
        return Optional.of(Objects.requireNonNull(transactions.execute(status -> {
            fence.requireCurrent(true);
            authorize(original, owner, type);
            var concurrent = records.findReuse(owner, type, installation, original.tenantId(), stepKey);
            if (concurrent.isPresent()) {
                if (!concurrent.orElseThrow().input().inputJson().equals(input)) throw failure("RETRY_INPUT_CHANGED");
                return lock(original, concurrent.orElseThrow().ref());
            }
            validation.lockPublishedSelection(original, selected, consumerTenant(original, owner), enabled);
            lockConfigurationTemplate(original, type == ExchangeResourceType.DATA_SOURCE ? source : null, owner);
            if (!records.lockHead(ref).filter(head::equals).isPresent()) throw failure("REUSE_TARGET_CHANGED");
            var fact = new ExchangeReuseSelection(ExchangePreparationInput.create(ref, input), selected, head, nativeAudit(ref),
                    type == ExchangeResourceType.DATA_SOURCE ? source : null, original.actor().actorId(), records.validationTime());
            records.recordReuse(fact);
            return fact;
        })));
    }

    public ExchangeReuseSelection verify(SecurityContext original, ExchangeCandidateRef ref, io.saasforge.metadata.installation.NativeExecutionFence fence) {
        outside();
        authorize(original, ref);
        var fact = records.findReuse(ref).orElseThrow(() -> failure("REUSE_SELECTION_REQUIRED"));
        var selected = validation.preparePublishedSelection(original, ref.owner(), ref.type(), ref.resourceId(), ref.versionId(),
                consumerTenant(original, ref.owner()), fact.head().enabled(), fence);
        if (!selected.equals(fact.selection()) || !records.findHead(ref).filter(fact.head()::equals).isPresent()) throw failure("REUSE_TARGET_CHANGED");
        if (fact.configurationTemplate() != null) requireConfigurationTemplate(original, fact.configurationTemplate(), ref.owner(), false);
        return fact;
    }

    /** Mandatory pure-DB fence in the application transaction; no approval is issued for reuse. */
    public ExchangeReuseSelection lock(SecurityContext original, ExchangeCandidateRef ref) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) throw failure("FINALIZATION_TRANSACTION_REQUIRED");
        authorize(original, ref);
        var fact = records.findReuse(ref).orElseThrow(() -> failure("REUSE_SELECTION_REQUIRED"));
        lockSelectedVersion(original, ref);
        if (!records.lockHead(ref).filter(fact.head()::equals).isPresent()) throw failure("REUSE_TARGET_CHANGED");
        return fact;
    }

    /** Receipt/final-graph checks may follow a legitimate native supersession; authored body, review and effective targets stay exact. */
    public ExchangeReuseSelection verifySelectedVersion(SecurityContext original, ExchangeCandidateRef ref, io.saasforge.metadata.installation.NativeExecutionFence fence) {
        outside();
        authorize(original, ref);
        var fact = records.findReuse(ref).orElseThrow(() -> failure("REUSE_SELECTION_REQUIRED"));
        var frozen = qualifiedSelection(fact);
        var actual = validation.preparePublishedSelection(original, ref.owner(), ref.type(), ref.resourceId(), ref.versionId(),
                consumerTenant(original, ref.owner()), fact.head().enabled(), fence);
        if (!frozen.equals(actual)) throw failure("REUSE_TARGET_CHANGED");
        if (fact.configurationTemplate() != null) requireConfigurationTemplate(original, fact.configurationTemplate(), ref.owner(), false);
        return fact;
    }

    public ExchangeReuseSelection lockSelectedVersion(SecurityContext original, ExchangeCandidateRef ref) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) throw failure("FINALIZATION_TRANSACTION_REQUIRED");
        authorize(original, ref);
        var fact = records.findReuse(ref).orElseThrow(() -> failure("REUSE_SELECTION_REQUIRED"));
        validation.lockPublishedSelection(original, qualifiedSelection(fact), consumerTenant(original, ref.owner()), fact.head().enabled());
        lockConfigurationTemplate(original, fact.configurationTemplate(), ref.owner());
        return fact;
    }

    private ExchangePublishedSelection qualifiedSelection(ExchangeReuseSelection fact) {
        var ref = fact.ref();
        if (!nativeAudit(ref).equals(fact.originAudit())) throw failure("REUSE_TARGET_CHANGED");
        var actual = validation.refreshPublishedSelection(fact.selection());
        if (!actual.contentDigest().equals(fact.selection().contentDigest())) throw failure("REUSE_TARGET_CHANGED");
        return actual;
    }

    private VersionAudit nativeAudit(ExchangeCandidateRef ref) {
        return switch (ref.type()) {
            case DATA_SOURCE -> sources.findExactVersion(ref.owner().appId(), ref.owner().tenantId(), ref.resourceId(), ref.versionId())
                    .filter(value -> value.isExecutableWhenPinned()).orElseThrow(() -> failure("REUSE_TARGET_CHANGED")).audit();
            case QUERY -> queries.findExactVersion(ref.owner().appId(), ref.owner().tenantId(), ref.resourceId(), ref.versionId())
                    .filter(value -> value.isExecutableWhenPinned()).orElseThrow(() -> failure("REUSE_TARGET_CHANGED")).audit();
            case TEMPLATE -> templates.findExactVersion(ref.owner().appId(), ref.owner().tenantId(), ref.resourceId(), ref.versionId())
                    .filter(value -> value.status() == ExchangeVersionStatus.PUBLISHED).orElseThrow(() -> failure("REUSE_TARGET_CHANGED")).audit();
        };
    }

    private boolean matchesTargets(SecurityContext original, ExchangeResourceType type, ExchangePublishedSelection selected,
            ExchangeCandidateBindings.DataSourceTarget source, ExchangeCandidateBindings.QueryTarget query,
            ExchangeInstallationWorkbookSource.Descriptor workbook) {
        return switch (type) {
            case DATA_SOURCE -> {
                if (source == null || query != null || workbook != null) yield false;
                var desired = requireConfigurationTemplate(original, source, selected.owner(), false);
                var actual = configurations.verifyOwnedPublishedBinding(original, selected.owner(), selected.dataSource().configurationRevisionId(),
                        selected.versionId(), selected.contentDigest());
                yield source.configurationIdentityDigest().equals(selected.dataSource().configurationIdentityDigest())
                        && source.connectionSnapshotDigest().equals(selected.dataSource().connectionSnapshotDigest())
                        && source.currentReference() == selected.dataSource().currentReference() && sameSecret(actual, desired);
            }
            case QUERY -> source != null && query == null && workbook == null && source.equals(selected.dataSource());
            case TEMPLATE -> source == null && Objects.equals(query, selected.query()) && (workbook == null ? selected.workbook() == null
                    : selected.workbook() != null && workbook.checksumSha256().equals(selected.workbook().checksumSha256())
                        && workbook.sizeBytes() == selected.workbook().sizeBytes() && workbook.contentType().equals(selected.workbook().contentType()));
        };
    }

    private boolean sameSecret(DataSourceConfigurationRevision actual, DataSourceConfigurationRevision desired) {
        // Both current references were checked against the application connection in this process.
        if (actual.currentReference() && desired.currentReference()) return true;
        if (actual.id().equals(desired.id())) return true;
        if (cipher == null || actual.secret() == null || desired.secret() == null) return false;
        try (var left = cipher.decrypt(actual.secret(), secretContext(actual)); var right = cipher.decrypt(desired.secret(), secretContext(desired))) {
            var leftPassword = left.passwordCopy();
            var rightPassword = right.passwordCopy();
            try { return left.username().equals(right.username()) && left.sensitiveProperties().equals(right.sensitiveProperties())
                    && Arrays.equals(leftPassword, rightPassword); }
            finally { Arrays.fill(leftPassword, '\0'); Arrays.fill(rightPassword, '\0'); }
        }
    }

    private static SecretContext secretContext(DataSourceConfigurationRevision value) {
        return new SecretContext(value.dataSourceId(), value.dataSourceVersionId(), value.owner());
    }

    private DataSourceConfigurationRevision requireConfigurationTemplate(SecurityContext original,
            ExchangeCandidateBindings.DataSourceTarget target, NativeMetadataOwner consumer, boolean locked) {
        var actual = locked ? configurations.lockOwnedPublishedBinding(original, target.owner(), target.configurationRevisionId(), target.versionId(), target.contentDigest())
                : configurations.verifyOwnedPublishedBinding(original, target.owner(), target.configurationRevisionId(), target.versionId(), target.contentDigest());
        if (!target.resourceId().equals(actual.dataSourceId()) || !target.contentDigest().equals(actual.dataSourceVersionDigest())
                || !target.configurationIdentityDigest().equals(actual.configurationIdentityDigest())
                || !target.connectionSnapshotDigest().equals(ExchangeContentDigest.sha256(
                    ExchangeJsonCanonicalizer.canonicalObject(actual.connectionSnapshotJson(), "connectionSnapshot")))
                || target.currentReference() != actual.currentReference()) throw failure("REUSE_TARGET_CHANGED");
        return actual;
    }

    private void lockConfigurationTemplate(SecurityContext original, ExchangeCandidateBindings.DataSourceTarget target, NativeMetadataOwner owner) {
        if (target != null) requireConfigurationTemplate(original, target, owner, true);
    }

    private Identity identity(NativeMetadataOwner owner, ExchangeResourceType type, String code, Long named) {
        return switch (type) {
            case DATA_SOURCE -> sources.findOwnedByCode(owner, code).map(parent -> new Identity(parent.dataSourceId(), named == null ? parent.currentPublishedVersionId() : named)).orElse(null);
            case QUERY -> queries.findOwnedByCode(owner, code).map(parent -> new Identity(parent.queryId(), named == null ? parent.currentPublishedVersionId() : named)).orElse(null);
            case TEMPLATE -> templates.findOwnedByCode(owner, code).map(parent -> new Identity(parent.templateId(), named == null ? parent.currentPublishedVersionId() : named)).orElse(null);
        };
    }

    private ObjectNode semantics(ExchangeResourceType type, Object value) {
        var tree = content(type, value);
        tree.remove("sourceRevision");
        if (type == ExchangeResourceType.QUERY) tree.remove("dataSource");
        if (type == ExchangeResourceType.TEMPLATE) tree.remove("query");
        return tree;
    }

    private ObjectNode content(ExchangeResourceType type, Object value) {
        boolean valid = switch (type) {
            case DATA_SOURCE -> value instanceof ExchangePortableContent.DataSource;
            case QUERY -> value instanceof ExchangePortableContent.Query;
            case TEMPLATE -> value instanceof ExchangePortableContent.Template;
        };
        if (!valid) throw failure("INPUT_TYPE_INVALID");
        return json.valueToTree(value);
    }

    private String input(Object content, Object source, Object query, Object workbook, Object named) {
        var values = new LinkedHashMap<String, Object>();
        values.put("content", content); values.put("dataSource", source); values.put("query", query); values.put("workbook", workbook); values.put("exactVersionId", named);
        try { return ExchangeJsonCanonicalizer.canonicalObject(json.writeValueAsString(values), "reuseInput"); }
        catch (JacksonException failure) { throw new IllegalArgumentException("EXCHANGE_INSTALLATION_INPUT_INVALID", failure); }
    }

    private void authorize(SecurityContext original, ExchangeCandidateRef ref) {
        ExchangeInstallationChecks.authorize(access, original, ref, permission(ref.type()));
    }
    private void authorize(SecurityContext original, NativeMetadataOwner owner, ExchangeResourceType type) {
        ExchangeInstallationChecks.authorizeOwner(access, original, owner, permission(type));
    }
    private static String permission(ExchangeResourceType type) {
        return switch (type) {
            case DATA_SOURCE -> ExchangePermissionCodes.DATA_SOURCE_UPDATE;
            case QUERY -> ExchangePermissionCodes.QUERY_UPDATE;
            case TEMPLATE -> ExchangePermissionCodes.TEMPLATE_UPDATE;
        };
    }
    private static Long consumerTenant(SecurityContext original, NativeMetadataOwner owner) { return owner.tenantId() == null ? original.tenantId() : owner.tenantId(); }
    private static Optional<ExchangeReuseSelection> unavailable(ExchangeConfigSource source, Long named) {
        if (source == ExchangeConfigSource.CODE || named != null) throw failure("REGISTERED_TARGET_MISMATCH");
        return Optional.empty();
    }
    private static void outside() { if (TransactionSynchronizationManager.isActualTransactionActive()) throw failure("PREPARATION_IN_TRANSACTION"); }
    private static IllegalStateException failure(String reason) { return new IllegalStateException("EXCHANGE_INSTALLATION_" + reason); }
    private record Identity(Long resourceId, Long versionId) { }
}
