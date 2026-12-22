package io.saasforge.reporting.application.release;

import tools.jackson.databind.JsonNode;
import io.saasforge.metadata.installation.NativeInstallationReference;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.compilation.ReportCompiler;
import io.saasforge.reporting.application.compilation.ReportDigestService;
import io.saasforge.reporting.application.compilation.ReportDependencySnapshotIdentity;
import io.saasforge.reporting.application.port.ReportBiReadPort;
import io.saasforge.reporting.application.port.ReportDatasetContract;
import io.saasforge.reporting.application.port.ReportDefinitionRepository;
import io.saasforge.reporting.application.port.ReportMetricContract;
import io.saasforge.reporting.application.port.ReportReleaseAccessPort;
import io.saasforge.reporting.application.port.ReportVersionDependencyRepository;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import io.saasforge.reporting.domain.definition.ReportDefinition;
import io.saasforge.reporting.domain.definition.ReportDefinitionPayload;
import io.saasforge.reporting.domain.definition.ReportVersion;
import io.saasforge.reporting.domain.definition.ReportVersionStatus;
import io.saasforge.reporting.domain.definition.ReportValidationResult;
import io.saasforge.reporting.domain.plan.ReportCompilationResult;
import io.saasforge.reporting.domain.plan.ReportDependency;
import io.saasforge.reporting.application.port.ReportDependencyResolutionMode;
import io.saasforge.reporting.domain.plan.ReportDependencyType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

public final class ReportMetadataReleaseService {

    public static final String RESOURCE_TYPE = "REPORT_VERSION";

    private final ReportDefinitionRepository definitions;
    private final ReportVersionRepository versions;
    private final ReportVersionDependencyRepository dependencies;
    private final ReportBiReadPort biReadPort;
    private final ReportReleaseAccessPort releaseAccess;
    private final ReportCompiler compiler;
    private final ReportCanonicalJson canonicalJson;
    private final ReportDigestService digests;
    private final Clock clock;
    private final Supplier<Long> ids;
    private final TransactionOperations transactions;

    public ReportMetadataReleaseService(
            ReportDefinitionRepository definitions,
            ReportVersionRepository versions,
            ReportVersionDependencyRepository dependencies,
            ReportBiReadPort biReadPort,
            ReportReleaseAccessPort releaseAccess,
            ReportCompiler compiler,
            ReportCanonicalJson canonicalJson,
            ReportDigestService digests,
            Clock clock,
            Supplier<Long> ids,
            TransactionOperations transactions
    ) {
        this.definitions = Objects.requireNonNull(definitions, "definitions");
        this.versions = Objects.requireNonNull(versions, "versions");
        this.dependencies = Objects.requireNonNull(dependencies, "dependencies");
        this.biReadPort = Objects.requireNonNull(biReadPort, "biReadPort");
        this.releaseAccess = Objects.requireNonNull(releaseAccess, "releaseAccess");
        this.compiler = Objects.requireNonNull(compiler, "compiler");
        this.canonicalJson = Objects.requireNonNull(canonicalJson, "canonicalJson");
        this.digests = Objects.requireNonNull(digests, "digests");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.ids = Objects.requireNonNull(ids, "ids");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
    }

    public record ParentContent(String code, String name, String description, boolean enabled) {
        public ParentContent {
            required(code, "code");
            required(name, "name");
        }
    }

    public record ExportedReport(
            ParentContent parent,
            int sourceRevision,
            String payloadJson,
            CompilerContract compilerContract,
            List<ReportDependency> dependencies,
            Map<ReportPortableReferenceCodec.ReferenceKey, PortableDependency> portableDependencies
    ) {
        public ExportedReport {
            Objects.requireNonNull(parent, "parent");
            if (sourceRevision <= 0) {
                throw new IllegalArgumentException("sourceRevision must be positive");
            }
            if (payloadJson == null || payloadJson.isBlank()) {
                throw new IllegalArgumentException("payloadJson is required");
            }
            Objects.requireNonNull(compilerContract, "compilerContract");
            dependencies = List.copyOf(Objects.requireNonNull(dependencies, "dependencies"));
            portableDependencies = Map.copyOf(Objects.requireNonNull(
                    portableDependencies, "portableDependencies"));
        }
    }

    public record CompilerContract(String compilerVersion, int planSchemaVersion) {
        public CompilerContract {
            required(compilerVersion, "compilerVersion");
            if (planSchemaVersion <= 0) {
                throw new IllegalArgumentException("planSchemaVersion must be positive");
            }
        }

        private static CompilerContract from(ReportCompilationResult compilation) {
            if (compilation == null || !compilation.valid() || compilation.plan() == null) {
                throw failure("REPORT_RELEASE_COMPILER_CONTRACT_UNAVAILABLE");
            }
            return new CompilerContract(
                    compilation.plan().compilerVersion(), compilation.plan().schemaVersion());
        }

        private static CompilerContract from(ReportValidationResult validation) {
            if (validation == null || !validation.successful()) {
                throw failure("REPORT_RELEASE_COMPILER_CONTRACT_UNAVAILABLE");
            }
            return new CompilerContract(
                    validation.compiledPlan().compilerVersion(),
                    validation.compiledPlan().schemaVersion());
        }
    }

    public record PortableDependency(
            String resourceType,
            String resourceCode,
            int sourceRevision,
            Long localVersionId,
            String contractDigest
    ) {
        public PortableDependency {
            required(resourceType, "resourceType");
            required(resourceCode, "resourceCode");
            if (sourceRevision <= 0) {
                throw new IllegalArgumentException("sourceRevision must be positive");
            }
            positive(localVersionId, "localVersionId");
            if (contractDigest == null || !contractDigest.matches("[0-9a-f]{64}")) {
                throw new IllegalArgumentException("contractDigest must be a SHA-256 digest");
            }
        }
    }

    public ExportedReport export(SecurityContext context, Long reportVersionId) {
        Trusted trusted = trusted(context);
        ReportVersion version = versions.findById(trusted.appId(), positive(reportVersionId, "reportVersionId"))
                .filter(ReportMetadataReleaseService::exportable)
                .orElseThrow(() -> failure("REPORT_RELEASE_VERSION_UNAVAILABLE"));
        ReportDefinition definition = definitions.findById(trusted.appId(), version.reportDefinitionId())
                .orElseThrow(() -> failure("REPORT_RELEASE_DEFINITION_UNAVAILABLE"));
        List<ReportDependency> persisted = dependencies.findByVersion(trusted.appId(), version.id())
                .stream().sorted().toList();
        List<ReportDependency> validated = version.validation().dependencies();
        if (!ReportDependencySnapshotIdentity.persistedIdentities(persisted)
                .equals(ReportDependencySnapshotIdentity.persistedIdentities(validated))) {
            throw failure("REPORT_RELEASE_DEPENDENCY_SNAPSHOT_MISMATCH");
        }
        PinnedSource pinned = pinSourceReferences(context, version.payload(), validated, definition.enabled());
        return new ExportedReport(
                new ParentContent(definition.code(), definition.name(), definition.description(), definition.enabled()),
                version.revisionNo(), canonicalJson.write(pinned.payload()),
                CompilerContract.from(version.validation()),
                validated, pinned.portableDependencies());
    }

    public ExportedReport export(
            SecurityContext context,
            String reportCode,
            int sourceRevision
    ) {
        Trusted trusted = trusted(context);
        ReportDefinition definition = definitions.findByCode(
                trusted.appId(), required(reportCode, "reportCode"))
                .orElseThrow(() -> failure("REPORT_RELEASE_DEFINITION_UNAVAILABLE"));
        ReportVersion version = versions.findByRevision(
                trusted.appId(), definition.id(), sourceRevision)
                .orElseThrow(() -> failure("REPORT_RELEASE_VERSION_UNAVAILABLE"));
        return export(context, version.id());
    }

    public ReportCompilationResult validateInstallation(
            SecurityContext context,
            ReportDefinitionPayload payload,
            Long installationId,
            CompilerContract sourceCompilerContract,
            List<ReportDependency> sourceDependencies
    ) {
        trusted(context);
        ReportCompilationResult result = compiler.compileForInstallation(
                context, Objects.requireNonNull(payload, "payload"),
                positive(installationId, "installationId"));
        if (!result.valid()) {
            throw failure("REPORT_RELEASE_TARGET_COMPILATION_FAILED");
        }
        if (!Objects.requireNonNull(sourceCompilerContract, "sourceCompilerContract")
                .equals(CompilerContract.from(result))) {
            throw failure("REPORT_RELEASE_COMPILER_CONTRACT_MISMATCH");
        }
        requireEquivalentDependencies(sourceDependencies, result.dependencies());
        return result;
    }

    public ReportVersion seal(
            SecurityContext context,
            ParentContent parent,
            ReportDefinitionPayload payload,
            NativeInstallationReference installation,
            String stepKey,
            CompilerContract sourceCompilerContract,
            List<ReportDependency> sourceDependencies,
            io.saasforge.metadata.installation.NativeExecutionFence fence
    ) {
        Trusted trusted = trusted(context);
        String requiredCode = Objects.requireNonNull(parent, "parent").code();
        String requiredStep = required(stepKey, "stepKey");
        NativeInstallationReference reference = Objects.requireNonNull(installation, "installation");
        Long requiredInstallation = reference.installationId();
        ReportCompilationResult compilation = validateInstallation(
                context, payload, requiredInstallation, sourceCompilerContract, sourceDependencies);
        Instant now = clock.instant();
        return Objects.requireNonNull(transactions.execute(status -> {
            fence.requireCurrent(true);
            ReportDefinition stable = definitions.findByCodeForUpdate(trusted.appId(), requiredCode)
                    .orElseGet(() -> {
                        ReportDefinition created = ReportDefinition.sealedTarget(
                                ids.get(), trusted.appId(), requiredCode, parent.name(), parent.description(),
                                trusted.actorId(), now);
                        definitions.insert(created);
                        return definitions.findByCodeForUpdate(trusted.appId(), requiredCode)
                                .orElseThrow(() -> failure("REPORT_RELEASE_DEFINITION_UNAVAILABLE"));
                    });
            String installedDigest = digests.installedDigest(canonicalJson.write(Map.of(
                    "parent", parent,
                    "definitionDigest", compilation.definitionContentDigest(),
                    "compiledPlanDigest", compilation.compiledPlanDigest(),
                    "compilerContract", CompilerContract.from(compilation),
                    "dependencies", installedDependencyContracts(compilation.dependencies()),
                    "preparation", reference,
                    "stepKey", requiredStep)));
            var existing = versions.findInstalledByStep(trusted.appId(), reference, requiredStep);
            if (existing.isPresent()) {
                var version = existing.get();
                if (!version.reportDefinitionId().equals(stable.id()) || !version.installedDigest().equals(installedDigest)
                        || version.status() != ReportVersionStatus.SEALED)
                    throw failure("REPORT_RELEASE_RETRY_SUBJECT_CHANGED");
                return version;
            }
            int revisionNo = versions.nextRevisionNo(trusted.appId(), stable.id());
            ReportVersion sealed = ReportVersion.sealed(
                    ids.get(), trusted.appId(), stable.id(), revisionNo, payload,
                    compilation.definitionContentDigest(), compilation, installedDigest,
                    trusted.actorId(), now);
            versions.insertSealed(sealed);
            dependencies.insertSealedDependencies(sealed, compilation.dependencies(), now);
            versions.recordSeal(sealed, reference, requiredStep, parent);
            return sealed;
        }));
    }

    public ParentContent installedParent(SecurityContext context, Long installationId, Long versionId) {
        Trusted trusted = trusted(context);
        return versions.findInstalledParent(trusted.appId(), positive(installationId, "installationId"),
                positive(versionId, "versionId")).orElseThrow(() -> failure("REPORT_RELEASE_PARENT_UNAVAILABLE"));
    }

    /** Exact owned preparation; no completed-step mapping or runtime admission is implied. */
    public ReportVersion verifyPrepared(SecurityContext context, NativeInstallationReference installation, Long versionId) {
        Trusted trusted = trusted(context);
        return versions.findPrepared(trusted.appId(), Objects.requireNonNull(installation, "installation"),
                        positive(versionId, "versionId"))
                .filter(value -> value.status() == ReportVersionStatus.SEALED)
                .orElseThrow(() -> failure("REPORT_RELEASE_CANDIDATE_SUBJECT_CHANGED"));
    }

    public ReportVersion verifyCandidate(SecurityContext context, NativeInstallationReference installation,
                                         String stepKey, Long versionId) {
        Trusted trusted = trusted(context);
        NativeInstallationReference reference = Objects.requireNonNull(installation, "installation");
        Long version = positive(versionId, "versionId");
        String step = required(stepKey, "stepKey");
        return versions.findInstalledByStep(trusted.appId(), reference, step)
                .filter(value -> value.id().equals(version) && value.status() == ReportVersionStatus.SEALED)
                .orElseThrow(() -> failure("REPORT_RELEASE_CANDIDATE_SUBJECT_CHANGED"));
    }

    public ReportVersion verify(
            SecurityContext context,
            Long installationId,
            Long reportVersionId,
            boolean validationOnly
    ) {
        Trusted trusted = trusted(context);
        Long requiredInstallation = positive(installationId, "installationId");
        Long requiredVersion = positive(reportVersionId, "reportVersionId");
        releaseAccess.requireAllowed(
                context, requiredInstallation, RESOURCE_TYPE, requiredVersion, validationOnly);
        return versions.findInstalled(trusted.appId(), requiredInstallation, requiredVersion)
                .orElseThrow(() -> failure("REPORT_RELEASE_VERSION_NOT_INSTALLED"));
    }

    private PinnedSource pinSourceReferences(
            SecurityContext context,
            ReportDefinitionPayload payload,
            List<ReportDependency> snapshot,
            boolean executable
    ) {
        ObjectNode root = (ObjectNode) canonicalJson.tree(payload).deepCopy();
        Map<Long, ReportDatasetContract> datasetContracts = new LinkedHashMap<>();
        Map<ReportPortableReferenceCodec.ReferenceKey, PortableDependency> portable =
                new LinkedHashMap<>();
        int index = 0;
        for (JsonNode node : root.path("datasets")) {
            ObjectNode dataset = (ObjectNode) node;
            String datasetKey = payload.datasets().get(index++).datasetKey();
            ReportDependency dependency = one(snapshot, ReportDependencyType.BI_DATASET_VERSION, datasetKey);
            ReportDatasetContract contract = executable
                    ? biReadPort.verifyDatasetVersionForExecution(context, positive(dependency.resourceId(), "datasetVersionId"))
                    : biReadPort.resolveDatasetForCompilation(context, positive(dependency.resourceId(), "datasetVersionId"),
                            ReportDependencyResolutionMode.INSPECT_PINNED_CONTENT);
            requireContract(dependency, contract.datasetVersionId(), contract.revisionNo(),
                    contract.contentDigest());
            datasetContracts.put(contract.datasetId(), contract);
            portable.put(new ReportPortableReferenceCodec.ReferenceKey(
                            ReportPortableReferenceCodec.DATASET_RESOURCE_TYPE,
                            contract.datasetVersionId()),
                    new PortableDependency(
                            ReportPortableReferenceCodec.DATASET_RESOURCE_TYPE,
                            contract.datasetCode(), contract.revisionNo(),
                            contract.datasetVersionId(), contract.contentDigest()));
            if (dataset.hasNonNull("datasetVersionId")
                    && dataset.get("datasetVersionId").longValue() != contract.datasetVersionId()) {
                throw failure("REPORT_RELEASE_DATASET_REFERENCE_MISMATCH");
            }
            dataset.put("datasetVersionId", contract.datasetVersionId());
        }
        Map<Long, ReportMetricContract> metrics = new LinkedHashMap<>();
        for (ReportDependency dependency : snapshot) {
            if (dependency.dependencyType() == ReportDependencyType.BI_METRIC_VERSION) {
                ReportMetricContract contract = executable
                        ? biReadPort.verifyMetricVersionForExecution(context, positive(dependency.resourceId(), "metricVersionId"))
                        : biReadPort.resolveMetricForCompilation(context, null, positive(dependency.resourceId(), "metricVersionId"),
                                ReportDependencyResolutionMode.INSPECT_PINNED_CONTENT);
                requireContract(dependency, contract.metricVersionId(), contract.revisionNo(),
                        contract.contentDigest());
                ReportDatasetContract dataset = datasetContracts.get(contract.datasetId());
                if (dataset == null
                        || !dataset.datasetVersionId().equals(contract.datasetVersionId())) {
                    throw failure("REPORT_RELEASE_METRIC_DATASET_MISMATCH");
                }
                metrics.put(contract.metricVersionId(), contract);
                portable.put(new ReportPortableReferenceCodec.ReferenceKey(
                                ReportPortableReferenceCodec.METRIC_RESOURCE_TYPE,
                                contract.metricVersionId()),
                        new PortableDependency(
                                ReportPortableReferenceCodec.METRIC_RESOURCE_TYPE,
                                dataset.datasetCode() + "." + contract.metricCode(),
                                contract.revisionNo(), contract.metricVersionId(),
                                contract.contentDigest()));
            }
        }
        pinMetricReferences(root, metrics);
        return new PinnedSource(canonicalJson.readDefinition(root), Map.copyOf(portable));
    }

    private void pinMetricReferences(JsonNode node, Map<Long, ReportMetricContract> metrics) {
        if (node == null) {
            return;
        }
        if (node.isObject()) {
            ObjectNode object = (ObjectNode) node;
            if ("METRIC_REF".equals(object.path("type").asText())) {
                ReportMetricContract contract;
                if (object.hasNonNull("metricVersionId")) {
                    contract = metrics.get(object.get("metricVersionId").longValue());
                } else {
                    long metricId = object.path("metricId").asLong(-1);
                    List<ReportMetricContract> matches = metrics.values().stream()
                            .filter(value -> value.metricId().equals(metricId)).toList();
                    contract = matches.size() == 1 ? matches.getFirst() : null;
                }
                if (contract == null) {
                    throw failure("REPORT_RELEASE_METRIC_REFERENCE_MISMATCH");
                }
                object.remove("metricId");
                object.put("metricVersionId", contract.metricVersionId());
                return;
            }
            object.properties().forEach(entry -> pinMetricReferences(entry.getValue(), metrics));
        } else if (node.isArray()) {
            node.forEach(value -> pinMetricReferences(value, metrics));
        }
    }

    private static void requireEquivalentDependencies(
            List<ReportDependency> source,
            List<ReportDependency> target
    ) {
        Objects.requireNonNull(source, "sourceDependencies");
        if (source.isEmpty()) {
            return;
        }
        if (!semanticDependencyContracts(source).equals(semanticDependencyContracts(target))) {
            throw failure("REPORT_RELEASE_DEPENDENCY_CONTRACT_MISMATCH");
        }
    }

    private static List<DependencyContract> semanticDependencyContracts(
            List<ReportDependency> values
    ) {
        return values.stream().map(value -> {
            if (value.dependencyType() == ReportDependencyType.BI_DATASET_VERSION
                    || value.dependencyType() == ReportDependencyType.BI_METRIC_VERSION) {
                return new DependencyContract(
                        value.dependencyType(), value.resourceKey(), null, null);
            }
            return new DependencyContract(
                    value.dependencyType(), value.resourceKey(), value.version(),
                    value.contentDigest());
        }).sorted(Comparator.comparing(DependencyContract::identity)).toList();
    }

    private static List<DependencyContract> installedDependencyContracts(
            List<ReportDependency> values
    ) {
        return values.stream().map(value -> new DependencyContract(
                        value.dependencyType(), value.resourceKey(), value.version(),
                        value.contentDigest()))
                .sorted(Comparator.comparing(DependencyContract::identity)).toList();
    }

    private static ReportDependency one(
            List<ReportDependency> values,
            ReportDependencyType type,
            String key
    ) {
        List<ReportDependency> matches = values.stream()
                .filter(value -> value.dependencyType() == type && value.resourceKey().equals(key))
                .toList();
        if (matches.size() != 1) {
            throw failure("REPORT_RELEASE_DEPENDENCY_SNAPSHOT_MISMATCH");
        }
        return matches.getFirst();
    }

    private static void requireContract(
            ReportDependency dependency,
            Long versionId,
            int revisionNo,
            String digest
    ) {
        if (!Objects.equals(dependency.resourceId(), versionId)
                || !dependency.version().equals(Integer.toString(revisionNo))
                || !dependency.contentDigest().equals(digest)) {
            throw failure("REPORT_RELEASE_DEPENDENCY_SNAPSHOT_MISMATCH");
        }
    }

    private static boolean exportable(ReportVersion version) {
        return (version.status() == ReportVersionStatus.PUBLISHED
                || version.status() == ReportVersionStatus.ARCHIVED)
                && version.validation() != null && version.validation().successful();
    }

    private static Trusted trusted(SecurityContext context) {
        Objects.requireNonNull(context, "context");
        if (context.appId() == null || context.appId() <= 0
                || context.tenantId() == null || context.tenantId() <= 0
                || context.actor().actorType() != PrincipalType.SYS_USER
                || context.actor().actorId() == null
                || context.actor().actorId() <= 0) {
            throw failure("REPORT_RELEASE_CONTEXT_INVALID");
        }
        return new Trusted(context.appId(), context.actor().actorId());
    }

    private static Long positive(Long value, String field) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(field + " is required");
        }
        return value;
    }

    private static String required(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " is required");
        }
        return value;
    }

    private static IllegalStateException failure(String code) {
        return new IllegalStateException(code);
    }

    private record Trusted(Long appId, Long actorId) {
    }

    private record PinnedSource(
            ReportDefinitionPayload payload,
            Map<ReportPortableReferenceCodec.ReferenceKey, PortableDependency> portableDependencies
    ) {
    }

    private record DependencyContract(
            ReportDependencyType type,
            String resourceKey,
            String version,
            String digest
    ) {
        private String identity() {
            return type + ":" + resourceKey + ":" + Objects.toString(version, "")
                    + ":" + Objects.toString(digest, "");
        }
    }
}
