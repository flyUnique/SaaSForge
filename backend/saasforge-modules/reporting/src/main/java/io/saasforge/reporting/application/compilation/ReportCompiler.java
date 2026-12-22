package io.saasforge.reporting.application.compilation;

import io.saasforge.bi.domain.semantic.MetricAggregation;
import io.saasforge.reporting.application.port.ReportBiReadPort;
import io.saasforge.reporting.application.port.ReportDatasetContract;
import io.saasforge.reporting.application.port.ReportDatasetFieldContract;
import io.saasforge.reporting.application.port.ReportDependencyResolutionMode;
import io.saasforge.reporting.application.port.ReportMetricContract;
import io.saasforge.reporting.application.renderer.ReportRendererCatalog;
import io.saasforge.reporting.application.renderer.ReportRendererSchemaValidator;
import io.saasforge.reporting.config.ReportingProperties;
import io.saasforge.reporting.domain.definition.ReportCellDefinition;
import io.saasforge.reporting.domain.definition.ReportCellKind;
import io.saasforge.reporting.domain.definition.ReportDatasetBinding;
import io.saasforge.reporting.domain.definition.ReportDatasetOrder;
import io.saasforge.reporting.domain.definition.ReportDefinitionPayload;
import io.saasforge.reporting.domain.definition.ReportRepeatRegion;
import io.saasforge.reporting.domain.definition.ReportResultSlot;
import io.saasforge.reporting.domain.definition.ReportSheetDefinition;
import io.saasforge.reporting.domain.definition.ReportSlotType;
import io.saasforge.reporting.domain.definition.ReportViewType;
import io.saasforge.reporting.domain.renderer.ReportRendererCapability;
import io.saasforge.reporting.domain.renderer.ReportRendererDefinition;
import io.saasforge.reporting.domain.renderer.ReportRendererSlotContract;
import io.saasforge.reporting.domain.formula.ReportAggregateOperation;
import io.saasforge.reporting.domain.formula.ReportAggregateScope;
import io.saasforge.reporting.domain.formula.ReportExpression;
import io.saasforge.reporting.domain.formula.ReportFunction;
import io.saasforge.reporting.domain.formula.ReportFunctionKind;
import io.saasforge.reporting.domain.formula.ReportFunctionRegistry;
import io.saasforge.reporting.domain.formula.ReportFunctionScope;
import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.reporting.domain.formula.ReportValueType;
import io.saasforge.reporting.domain.plan.CompiledReportPlan;
import io.saasforge.reporting.domain.plan.ReportCompilationResult;
import io.saasforge.reporting.domain.plan.ReportDependency;
import io.saasforge.reporting.domain.plan.ReportDependencyType;
import io.saasforge.reporting.domain.plan.ReportPlanLayer;
import io.saasforge.reporting.domain.plan.ReportPlanNode;
import io.saasforge.reporting.domain.plan.ReportValidationIssue;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

public final class ReportCompiler {

    private static final String COMPILER_VERSION = "report-compiler-v1";

    private final ReportBiReadPort biReadPort;
    private final ReportFunctionRegistry functions;
    private final ReportingProperties properties;
    private final ReportCanonicalJson canonicalJson;
    private final ReportDigestService digests;
    private final ReportLayoutValidator layoutValidator;
    private final ReportExpressionTypeChecker typeChecker;
    private final ReportRendererCatalog rendererCatalog;
    private final ReportRendererSchemaValidator rendererSchemaValidator;

    public ReportCompiler(
            ReportBiReadPort biReadPort,
            ReportFunctionRegistry functions,
            ReportingProperties properties,
            ReportCanonicalJson canonicalJson,
            ReportDigestService digests
    ) {
        this(biReadPort, functions, properties, canonicalJson, digests,
                new ReportLayoutValidator(), new ReportExpressionTypeChecker(functions),
                new ReportRendererCatalog(List.of()), new ReportRendererSchemaValidator());
    }

    public ReportCompiler(
            ReportBiReadPort biReadPort,
            ReportFunctionRegistry functions,
            ReportingProperties properties,
            ReportCanonicalJson canonicalJson,
            ReportDigestService digests,
            ReportLayoutValidator layoutValidator,
            ReportExpressionTypeChecker typeChecker
    ) {
        this(biReadPort, functions, properties, canonicalJson, digests, layoutValidator, typeChecker,
                new ReportRendererCatalog(List.of()), new ReportRendererSchemaValidator());
    }

    public ReportCompiler(
            ReportBiReadPort biReadPort,
            ReportFunctionRegistry functions,
            ReportingProperties properties,
            ReportCanonicalJson canonicalJson,
            ReportDigestService digests,
            ReportRendererCatalog rendererCatalog,
            ReportRendererSchemaValidator rendererSchemaValidator
    ) {
        this(biReadPort, functions, properties, canonicalJson, digests,
                new ReportLayoutValidator(), new ReportExpressionTypeChecker(functions),
                rendererCatalog, rendererSchemaValidator);
    }

    public ReportCompiler(
            ReportBiReadPort biReadPort,
            ReportFunctionRegistry functions,
            ReportingProperties properties,
            ReportCanonicalJson canonicalJson,
            ReportDigestService digests,
            ReportLayoutValidator layoutValidator,
            ReportExpressionTypeChecker typeChecker,
            ReportRendererCatalog rendererCatalog,
            ReportRendererSchemaValidator rendererSchemaValidator
    ) {
        this.biReadPort = Objects.requireNonNull(biReadPort, "biReadPort");
        this.functions = Objects.requireNonNull(functions, "functions");
        this.properties = Objects.requireNonNull(properties, "properties");
        this.canonicalJson = Objects.requireNonNull(canonicalJson, "canonicalJson");
        this.digests = Objects.requireNonNull(digests, "digests");
        this.layoutValidator = Objects.requireNonNull(layoutValidator, "layoutValidator");
        this.typeChecker = Objects.requireNonNull(typeChecker, "typeChecker");
        this.rendererCatalog = Objects.requireNonNull(rendererCatalog, "rendererCatalog");
        this.rendererSchemaValidator = Objects.requireNonNull(rendererSchemaValidator, "rendererSchemaValidator");
    }

    public ReportCompilationResult validate(SecurityContext context, ReportDefinitionPayload definition) {
        return compile(context, definition, false, null);
    }

    /** Reuse the compiler's stable-ID-ordered Dataset -> Metric locks before the consumer row lock. */
    public void lockPublicationDependencies(SecurityContext context, ReportDefinitionPayload definition) {
        ReportCompilationResult inspected = compileForPublication(context, definition);
        if (!inspected.valid()) throw new IllegalStateException("REPORT_PUBLICATION_DEPENDENCY_INVALID");
    }

    /** Same publication validation without row locks or changes, for a reviewable application preview. */
    public ReportCompilationResult previewPublication(SecurityContext context, ReportDefinitionPayload definition) {
        return compile(context, definition, true, null, false);
    }

    public ReportCompilationResult compileForPublication(
            SecurityContext context,
            ReportDefinitionPayload definition
    ) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException(
                    "report publication compilation requires an active transaction");
        }
        return compile(context, definition, true, null);
    }

    public ReportCompilationResult previewSelectedPublication(SecurityContext context, ReportDefinitionPayload definition,
                                                               ReportDependencySelections selections) {
        requireSelectedReferences(definition, selections);
        return compile(context, definition, true, null, false, new SelectedDependencies(selections, true));
    }

    public ReportCompilationResult compileSelectedPublication(SecurityContext context, ReportDefinitionPayload definition,
                                                               ReportDependencySelections selections) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("report publication compilation requires an active transaction");
        }
        requireSelectedReferences(definition, selections);
        return compile(context, definition, true, null, true, new SelectedDependencies(selections, true));
    }

    /** Validates published content for a disabled consumer, without admitting execution. */
    public ReportCompilationResult previewSelectedContent(SecurityContext context, ReportDefinitionPayload definition,
            ReportDependencySelections selections) {
        requireSelectedReferences(definition, selections);
        return compile(context, definition, true, null, false, new SelectedDependencies(selections, false));
    }

    public ReportCompilationResult compileSelectedContent(SecurityContext context, ReportDefinitionPayload definition,
            ReportDependencySelections selections) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("report publication compilation requires an active transaction");
        }
        requireSelectedReferences(definition, selections);
        return compile(context, definition, true, null, true, new SelectedDependencies(selections, false));
    }

    private record SelectedDependencies(ReportDependencySelections selections, boolean executable) {
        private ReportDependencyResolutionMode mode(ReportDependencyType type, Long versionId, boolean locking) {
            var mode = selections.mode(type, versionId, locking);
            return executable ? mode : mode.contentOnly();
        }
    }

    private void requireSelectedReferences(ReportDefinitionPayload definition, ReportDependencySelections selections) {
        Objects.requireNonNull(definition, "definition");
        Objects.requireNonNull(selections, "selections");
        Set<ReportDependencySelections.Reference> expected = new java.util.HashSet<>();
        definition.datasets().forEach(binding -> expected.add(new ReportDependencySelections.Reference(
                ReportDependencyType.BI_DATASET_VERSION, binding.datasetVersionId())));
        TreeMap<MetricSelector, ReportExpression.MetricRef> metrics = new TreeMap<>();
        collectMetricRefs(definition, metrics);
        metrics.values().forEach(ref -> {
            if (ref.metricId() != null) throw new IllegalArgumentException("REPORT_PUBLICATION_EXACT_VERSION_REQUIRED");
            expected.add(new ReportDependencySelections.Reference(ReportDependencyType.BI_METRIC_VERSION, ref.metricVersionId()));
        });
        selections.requireReferences(Set.copyOf(expected));
    }

    public ReportCompilationResult compileForInstallation(
            SecurityContext context,
            ReportDefinitionPayload definition,
            Long bindingId
    ) {
        if (bindingId == null || bindingId <= 0) {
            throw new IllegalArgumentException("bindingId is required");
        }
        return compile(context, definition, true, bindingId);
    }

    private ReportCompilationResult compile(
            SecurityContext context,
            ReportDefinitionPayload definition,
            boolean publication,
            Long installationBindingId
    ) {
        return compile(context, definition, publication, installationBindingId, true);
    }

    private ReportCompilationResult compile(SecurityContext context, ReportDefinitionPayload definition,
                                            boolean publication, Long installationBindingId, boolean lockDependencies) {
        return compile(context, definition, publication, installationBindingId, lockDependencies, null);
    }

    private ReportCompilationResult compile(SecurityContext context, ReportDefinitionPayload definition,
            boolean publication, Long installationBindingId, boolean lockDependencies, SelectedDependencies selections) {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(definition, "definition");
        String definitionJson = canonicalJson.write(definition);
        String definitionDigest = digests.definitionDigest(definitionJson);
        List<ReportValidationIssue> issues = new ArrayList<>();
        SortedSet<ReportDependency> dependencies = new TreeSet<>();

        validateTopLevelLimits(definition, definitionJson, issues);
        if (publication) validatePublishedFormats(definition, issues);
        layoutValidator.validate(definition, issues);
        validatePresentation(definition, dependencies, issues);

        ResolvedInputs inputs = resolveInputs(
                context, definition, publication && lockDependencies, installationBindingId, dependencies, issues, selections);
        validateDatasets(definition, inputs, dependencies, issues);
        validateRegions(definition, inputs, issues);
        validateExpressionContracts(definition, inputs, issues);
        validateResultSlots(definition, issues);

        TreeMap<String, ReportPlanNode> nodes = new TreeMap<>();
        definition.parameters().stream()
                .sorted(Comparator.comparing(parameter -> parameter.parameterKey()))
                .forEach(parameter -> nodes.put("parameter:" + parameter.parameterKey(),
                        new ReportPlanNode.ParameterNode("parameter:" + parameter.parameterKey(),
                                parameter.parameterKey(), parameter.valueType())));
        definition.datasets().stream()
                .sorted(Comparator.comparing(ReportDatasetBinding::datasetKey))
                .forEach(binding -> {
                    ReportDatasetContract resolved = inputs.datasets().get(binding.datasetKey());
                    if (resolved != null) {
                        nodes.put("dataset:" + binding.datasetKey(),
                                new ReportPlanNode.DatasetNode("dataset:" + binding.datasetKey(),
                                        binding.datasetKey(), resolved.datasetVersionId(),
                                        parameterDependencies(binding.parameterBindings().values())));
                    }
                });

        ReportExpressionTypeChecker checker = typeChecker;
        Map<String, ReportValueType> parameters = definition.parameters().stream()
                .collect(Collectors.toMap(parameter -> parameter.parameterKey(),
                        parameter -> parameter.valueType(), (left, right) -> left, TreeMap::new));
        Map<String, ReportValueType> cells = definition.workbook().sheets().stream()
                .flatMap(sheet -> sheet.cells().stream())
                .collect(Collectors.toMap(ReportCellDefinition::cellKey,
                        ReportCellDefinition::valueType, (left, right) -> left, TreeMap::new));

        for (ReportSheetDefinition sheet : definition.workbook().sheets()) {
            for (ReportRepeatRegion region : sheet.repeatRegions().stream()
                    .sorted(Comparator.comparing(ReportRepeatRegion::regionKey)).toList()) {
                TreeSet<String> filterDependencies = new TreeSet<>();
                filterDependencies.add("dataset:" + region.datasetKey());
                if (region.rowFilter() != null) {
                    validateRowFilter(region.rowFilter(), region.regionKey(),
                            inputs.bindings().get(region.datasetKey()), issues);
                    ReportValueType filterType = checker.typeOf(region.rowFilter(),
                            typingContext(cells, parameters, inputs, new CellRegionContext(region, true)),
                            issues, dependencies, region.regionKey());
                    if (filterType != ReportValueType.BOOLEAN) {
                        issues.add(issue("REPORT_ROW_FILTER_TYPE", region.regionKey(), List.of()));
                    }
                    filterDependencies.addAll(parameterDependencies(List.of(region.rowFilter())));
                }
                if (region.groupByExpression() != null) {
                    validateRowFilter(region.groupByExpression(), region.regionKey(),
                            inputs.bindings().get(region.datasetKey()), issues);
                    ReportValueType groupType = checker.typeOf(region.groupByExpression(),
                            typingContext(cells, parameters, inputs, new CellRegionContext(region, true)),
                            issues, dependencies, region.regionKey());
                    if (groupType != ReportValueType.TEXT) {
                        issues.add(issue("REPORT_GROUP_EXPRESSION_TYPE", region.regionKey(), List.of()));
                    }
                    filterDependencies.addAll(parameterDependencies(List.of(region.groupByExpression())));
                }
                nodes.put("rowmap:" + region.regionKey(), new ReportPlanNode.RowMapNode(
                        "rowmap:" + region.regionKey(), region.regionKey(), region.datasetKey(),
                        List.copyOf(filterDependencies), region.rowFilter()));
            }
            for (ReportCellDefinition cell : sheet.cells().stream()
                    .sorted(Comparator.comparing(ReportCellDefinition::cellKey)).toList()) {
                if (cell.expression() == null) {
                    continue;
                }
                CellRegionContext regionContext = regionContext(sheet, cell);
                if (regionContext.region() != null && regionContext.region().isGroupBandRow(cell.position().rowIndex())) {
                    validateGroupBandExpression(cell.expression(), regionContext.region(), sheet, false, issues, cell.cellKey());
                }
                ReportExpressionTypeChecker.TypingContext typingContext = typingContext(
                        cells, parameters, inputs, regionContext);
                ReportValueType actualType = checker.typeOf(cell.expression(), typingContext,
                        issues, dependencies, cell.cellKey());
                if (actualType != ReportValueType.ERROR && actualType != cell.valueType()) {
                    issues.add(issue("REPORT_FORMULA_TYPE_ERROR", cell.cellKey(), List.of()));
                }
                ReportExpression rewritten = rewrite(cell.expression(), inputs, typingContext,
                        nodes, dependencies, issues, cell.cellKey(), false);
                TreeSet<String> deps = new TreeSet<>(expressionDependencies(rewritten));
                if (regionContext.inItemBand()) {
                    deps.add("rowmap:" + regionContext.region().regionKey());
                }
                nodes.put("cell:" + cell.cellKey(), new ReportPlanNode.FormulaNode(
                        "cell:" + cell.cellKey(), cell.cellKey(), rewritten, cell.valueType(),
                        List.copyOf(deps)));
            }
        }

        definition.resultSlots().stream()
                .sorted(Comparator.comparing(ReportResultSlot::slotKey))
                .forEach(slot -> nodes.put("slot:" + slot.slotKey(),
                        new ReportPlanNode.SlotNode("slot:" + slot.slotKey(),
                                slot.slotKey(), slotDependencies(definition, slot))));
        addStaticCellDependencyNodes(definition, nodes, issues);

        ReportGraph graph = new ReportGraph(nodes.entrySet().stream().collect(Collectors.toMap(
                Map.Entry::getKey,
                entry -> new TreeSet<>(entry.getValue().dependencyKeys()))));
        List<String> cycle = graph.cycle();
        if (!cycle.isEmpty()) {
            issues.add(issue("REPORT_FORMULA_CYCLE", "formula", cycle));
        }
        if (nodes.size() > properties.getLimits().getMaximumDagNodes()) {
            issues.add(issue("REPORT_MAXIMUM_DAG_NODES", "plan", List.of()));
        }
        if (!issues.isEmpty()) {
            return invalid(definitionDigest, dependencies, issues);
        }

        List<ReportPlanLayer> layers = graph.topologicalLayers().stream()
                .map(ReportPlanLayer::new)
                .toList();
        String provisional = canonicalJson.write(Map.of(
                "compilerVersion", COMPILER_VERSION,
                "schemaVersion", 1,
                "canonicalDefinition", canonicalJson.tree(definition),
                "definitionContentDigest", definitionDigest,
                "nodes", nodes,
                "layers", layers,
                "dependencies", dependencies));
        String planDigest = digests.compiledPlanDigest(provisional);
        CompiledReportPlan plan = new CompiledReportPlan(COMPILER_VERSION, 1,
                canonicalJson.tree(definition), nodes, layers, List.copyOf(dependencies),
                definitionDigest, planDigest);
        String finalPlanJson = canonicalJson.write(plan);
        if (finalPlanJson.getBytes(StandardCharsets.UTF_8).length
                > properties.getLimits().getCompiledPlanBytes()) {
            return invalid(definitionDigest, dependencies,
                    List.of(issue("REPORT_COMPILED_PLAN_TOO_LARGE", "plan", List.of())));
        }
        return new ReportCompilationResult(plan, definitionDigest, planDigest,
                List.copyOf(dependencies), List.of());
    }

    private void validateTopLevelLimits(
            ReportDefinitionPayload definition,
            String definitionJson,
            List<ReportValidationIssue> issues
    ) {
        if (definitionJson.getBytes(StandardCharsets.UTF_8).length
                > properties.getLimits().getDefinitionBytes()) {
            issues.add(issue("REPORT_DEFINITION_TOO_LARGE", "definition", List.of()));
        }
        if (definition.datasets().size() > properties.getLimits().getMaximumDatasets()) {
            issues.add(issue("REPORT_MAXIMUM_DATASETS", "datasets", List.of()));
        }
        if (definition.workbook().sheets().size() > properties.getLimits().getMaximumSheets()) {
            issues.add(issue("REPORT_MAXIMUM_SHEETS", "workbook", List.of()));
        }
    }

    private void validatePresentation(
            ReportDefinitionPayload definition,
            SortedSet<ReportDependency> dependencies,
            List<ReportValidationIssue> issues
    ) {
        if (definition.presentation().viewType() == ReportViewType.WORKBOOK) {
            return;
        }
        Optional<ReportRendererDefinition> found = rendererCatalog.find(
                definition.presentation().rendererKey(), definition.presentation().rendererContractVersion());
        if (found.isEmpty()) {
            String code = rendererCatalog.definitions().stream()
                    .anyMatch(renderer -> renderer.rendererKey().equals(definition.presentation().rendererKey()))
                    ? "REPORT_RENDERER_CONTRACT_VERSION_MISMATCH"
                    : "REPORT_RENDERER_UNKNOWN";
            issues.add(issue(code, "presentation.rendererKey",
                    List.of(definition.presentation().rendererKey())));
            return;
        }
        ReportRendererDefinition renderer = found.get();
        if (!renderer.capabilities().contains(ReportRendererCapability.SCREEN)) {
            issues.add(issue("REPORT_RENDERER_SCREEN_UNSUPPORTED", "presentation.rendererKey",
                    List.of(renderer.rendererKey())));
        }
        validateRendererSlots(definition.resultSlots(), renderer, issues);
        rendererSchemaValidator.validate(renderer.configSchema(), definition.presentation().rendererConfig(), issues);
        dependencies.add(new ReportDependency(ReportDependencyType.REPORT_RENDERER, renderer.rendererKey(), null,
                renderer.contractVersion(), rendererCatalog.contentDigest(renderer.rendererKey(), renderer.contractVersion())));
    }

    private static void validateRendererSlots(
            List<ReportResultSlot> resultSlots,
            ReportRendererDefinition renderer,
            List<ReportValidationIssue> issues
    ) {
        Map<String, ReportSlotType> slotTypes = resultSlots.stream().collect(Collectors.toMap(
                ReportResultSlot::slotKey, ReportResultSlot::type));
        for (ReportRendererSlotContract required : renderer.requiredSlots()) {
            ReportSlotType actual = slotTypes.get(required.slotKey());
            if (actual == null) {
                issues.add(issue("REPORT_RENDERER_REQUIRED_SLOT_MISSING", "resultSlots",
                        List.of(required.slotKey())));
            } else if (actual != required.slotType()) {
                issues.add(issue("REPORT_RENDERER_SLOT_TYPE_MISMATCH", "resultSlots",
                        List.of(required.slotKey())));
            }
        }
        for (ReportRendererSlotContract optional : renderer.optionalSlots()) {
            ReportSlotType actual = slotTypes.get(optional.slotKey());
            if (actual != null && actual != optional.slotType()) {
                issues.add(issue("REPORT_RENDERER_SLOT_TYPE_MISMATCH", "resultSlots",
                        List.of(optional.slotKey())));
            }
        }
    }

    private ResolvedInputs resolveInputs(
            SecurityContext context,
            ReportDefinitionPayload definition,
            boolean publication,
            Long installationBindingId,
            SortedSet<ReportDependency> dependencies,
            List<ReportValidationIssue> issues,
            SelectedDependencies selections
    ) {
        if (selections != null) {
            ResolvedInputs inspected = resolveInputsInDefinitionOrder(context, definition,
                    ReportDependencyResolutionMode.INSPECT, publication ? new TreeSet<>() : dependencies,
                    publication ? new ArrayList<>() : issues, selections);
            return publication ? resolveInputsForPublicationLock(context, inspected, dependencies, issues, selections) : inspected;
        }
        if (installationBindingId != null) {
            return resolveInputsForInstallation(
                    context, definition, installationBindingId, dependencies, issues);
        }
        if (!publication) {
            return resolveInputsInDefinitionOrder(context, definition,
                    ReportDependencyResolutionMode.INSPECT, dependencies, issues);
        }
        ResolvedInputs inspected = resolveInputsInDefinitionOrder(context, definition,
                ReportDependencyResolutionMode.INSPECT, new TreeSet<>(), new ArrayList<>());
        return resolveInputsForPublicationLock(context, inspected, dependencies, issues, null);
    }

    private ResolvedInputs resolveInputsForInstallation(
            SecurityContext context,
            ReportDefinitionPayload definition,
            Long bindingId,
            SortedSet<ReportDependency> dependencies,
            List<ReportValidationIssue> issues
    ) {
        TreeMap<String, ReportDatasetBinding> bindings = definition.datasets().stream()
                .sorted(Comparator.comparing(ReportDatasetBinding::datasetKey))
                .collect(Collectors.toMap(ReportDatasetBinding::datasetKey, binding -> binding,
                        (left, right) -> left, TreeMap::new));
        TreeMap<String, ReportDatasetContract> datasets = new TreeMap<>();
        for (ReportDatasetBinding binding : bindings.values()) {
            if (binding.datasetVersionId() == null) {
                throw new IllegalArgumentException(
                        "report installation requires exact datasetVersionId references");
            }
            ReportDatasetContract dataset = biReadPort.verifyDatasetVersionForInstallation(
                    context, bindingId, binding.datasetVersionId(), true);
            datasets.put(binding.datasetKey(), dataset);
            dependencies.add(new ReportDependency(ReportDependencyType.BI_DATASET_VERSION,
                    binding.datasetKey(), dataset.datasetVersionId(),
                    Integer.toString(dataset.revisionNo()), dataset.contentDigest()));
        }
        TreeMap<String, Map<String, ReportValueType>> datasetFields = datasetFields(datasets);
        TreeMap<MetricSelector, ReportExpression.MetricRef> selectors = new TreeMap<>();
        collectMetricRefs(definition, selectors);
        LinkedHashMap<ReportExpression.MetricRef, ReportMetricContract> metrics = new LinkedHashMap<>();
        for (ReportExpression.MetricRef ref : selectors.values()) {
            if (ref.metricId() != null || ref.metricVersionId() == null) {
                throw new IllegalArgumentException(
                        "report installation requires exact metricVersionId references");
            }
            ReportMetricContract metric = biReadPort.verifyMetricVersionForInstallation(
                    context, bindingId, ref.metricVersionId(), true);
            metrics.put(ref, metric);
            dependencies.add(new ReportDependency(ReportDependencyType.BI_METRIC_VERSION,
                    "metric:" + metric.metricCode(), metric.metricVersionId(),
                    Integer.toString(metric.revisionNo()), metric.contentDigest()));
        }
        validateMetricDatasetVersions(datasets, metrics.values(), issues);
        return new ResolvedInputs(bindings, datasets, datasetFields, Map.copyOf(metrics));
    }

    private ResolvedInputs resolveInputsInDefinitionOrder(
            SecurityContext context,
            ReportDefinitionPayload definition,
            ReportDependencyResolutionMode mode,
            SortedSet<ReportDependency> dependencies,
            List<ReportValidationIssue> issues
    ) {
        return resolveInputsInDefinitionOrder(context, definition, mode, dependencies, issues, null);
    }

    private ResolvedInputs resolveInputsInDefinitionOrder(SecurityContext context, ReportDefinitionPayload definition,
            ReportDependencyResolutionMode mode, SortedSet<ReportDependency> dependencies,
            List<ReportValidationIssue> issues, SelectedDependencies selections) {
        TreeMap<String, ReportDatasetBinding> bindings = definition.datasets().stream()
                .sorted(Comparator.comparing(ReportDatasetBinding::datasetKey))
                .collect(Collectors.toMap(ReportDatasetBinding::datasetKey, binding -> binding,
                        (left, right) -> left, TreeMap::new));
        TreeMap<String, ReportDatasetContract> datasets = new TreeMap<>();
        for (ReportDatasetBinding binding : bindings.values()) {
            ReportDatasetContract dataset = biReadPort.resolveDatasetForCompilation(
                    context, binding.datasetVersionId(), selections == null ? mode
                            : selections.mode(ReportDependencyType.BI_DATASET_VERSION, binding.datasetVersionId(), false));
            datasets.put(binding.datasetKey(), dataset);
            dependencies.add(new ReportDependency(ReportDependencyType.BI_DATASET_VERSION,
                    binding.datasetKey(), dataset.datasetVersionId(),
                    Integer.toString(dataset.revisionNo()), dataset.contentDigest()));
        }

        TreeMap<String, Map<String, ReportValueType>> datasetFields = datasetFields(datasets);

        TreeMap<MetricSelector, ReportExpression.MetricRef> metricSelectors = new TreeMap<>();
        collectMetricRefs(definition, metricSelectors);
        LinkedHashMap<ReportExpression.MetricRef, ReportMetricContract> metrics =
                new LinkedHashMap<>();
        for (ReportExpression.MetricRef ref : metricSelectors.values()) {
            ReportMetricContract metric = biReadPort.resolveMetricForCompilation(context,
                    ref.metricId(), ref.metricVersionId(), selections == null ? mode
                            : selections.mode(ReportDependencyType.BI_METRIC_VERSION, ref.metricVersionId(), false));
            metrics.put(ref, metric);
            dependencies.add(new ReportDependency(ReportDependencyType.BI_METRIC_VERSION,
                    "metric:" + metric.metricCode(), metric.metricVersionId(),
                    Integer.toString(metric.revisionNo()), metric.contentDigest()));
        }

        validateMetricDatasetVersions(datasets, metrics.values(), issues);

        return new ResolvedInputs(bindings, datasets, datasetFields, Map.copyOf(metrics));
    }

    private static void validateMetricDatasetVersions(
            SortedMap<String, ReportDatasetContract> datasets,
            java.util.Collection<ReportMetricContract> metrics,
            List<ReportValidationIssue> issues
    ) {
        Set<Long> datasetVersions = datasets.values().stream()
                .map(ReportDatasetContract::datasetVersionId)
                .collect(Collectors.toSet());
        for (ReportMetricContract metric : metrics) {
            if (!datasetVersions.contains(metric.datasetVersionId())) {
                issues.add(issue("REPORT_METRIC_DATASET_VERSION_MISMATCH",
                        "metric:" + metric.metricCode(), List.of()));
            }
        }
    }

    private ResolvedInputs resolveInputsForPublicationLock(
            SecurityContext context,
            ResolvedInputs inspected,
            SortedSet<ReportDependency> dependencies,
            List<ReportValidationIssue> issues,
            SelectedDependencies selections
    ) {
        TreeMap<String, ReportDatasetContract> datasets = new TreeMap<>();
        inspected.datasets().entrySet().stream()
                .map(entry -> new DatasetLockTarget(entry.getKey(),
                        inspected.bindings().get(entry.getKey()), entry.getValue().datasetId()))
                .sorted()
                .forEach(target -> {
                    ReportDatasetContract dataset = biReadPort.resolveDatasetForCompilation(
                            context, target.binding().datasetVersionId(),
                            selections == null ? ReportDependencyResolutionMode.LOCK_FOR_PUBLICATION
                                    : selections.mode(ReportDependencyType.BI_DATASET_VERSION, target.binding().datasetVersionId(), true));
                    datasets.put(target.datasetKey(), dataset);
                    dependencies.add(new ReportDependency(ReportDependencyType.BI_DATASET_VERSION,
                            target.datasetKey(), dataset.datasetVersionId(),
                            Integer.toString(dataset.revisionNo()), dataset.contentDigest()));
                });

        TreeMap<String, Map<String, ReportValueType>> datasetFields = datasetFields(datasets);
        LinkedHashMap<ReportExpression.MetricRef, ReportMetricContract> metrics = new LinkedHashMap<>();
        inspected.metrics().entrySet().stream()
                .map(entry -> new MetricLockTarget(entry.getKey(), entry.getValue().metricId()))
                .sorted()
                .forEach(target -> {
                    ReportExpression.MetricRef ref = target.ref();
                    ReportMetricContract metric = biReadPort.resolveMetricForCompilation(context,
                            ref.metricId(), ref.metricVersionId(),
                            selections == null ? ReportDependencyResolutionMode.LOCK_FOR_PUBLICATION
                                    : selections.mode(ReportDependencyType.BI_METRIC_VERSION, ref.metricVersionId(), true));
                    metrics.put(ref, metric);
                    dependencies.add(new ReportDependency(ReportDependencyType.BI_METRIC_VERSION,
                            "metric:" + metric.metricCode(), metric.metricVersionId(),
                            Integer.toString(metric.revisionNo()), metric.contentDigest()));
                });

        validateMetricDatasetVersions(datasets, metrics.values(), issues);
        return new ResolvedInputs(inspected.bindings(), datasets, datasetFields, Map.copyOf(metrics));
    }

    private static TreeMap<String, Map<String, ReportValueType>> datasetFields(
            SortedMap<String, ReportDatasetContract> datasets
    ) {
        TreeMap<String, Map<String, ReportValueType>> datasetFields = new TreeMap<>();
        for (Map.Entry<String, ReportDatasetContract> entry : datasets.entrySet()) {
            TreeMap<String, ReportValueType> fields = new TreeMap<>();
            for (ReportDatasetFieldContract field : entry.getValue().outputFields()) {
                fields.put(field.fieldKey(), field.valueType());
            }
            datasetFields.put(entry.getKey(), Map.copyOf(fields));
        }
        return datasetFields;
    }

    private void validateDatasets(
            ReportDefinitionPayload definition,
            ResolvedInputs inputs,
            SortedSet<ReportDependency> dependencies,
            List<ReportValidationIssue> issues
    ) {
        Set<String> orderedDatasetKeys = definition.workbook().sheets().stream()
                .flatMap(sheet -> sheet.repeatRegions().stream())
                .map(ReportRepeatRegion::datasetKey)
                .collect(Collectors.toCollection(TreeSet::new));
        definition.resultSlots().stream()
                .filter(slot -> slot.type() == ReportSlotType.TABLE && slot.datasetKey() != null)
                .map(ReportResultSlot::datasetKey)
                .forEach(orderedDatasetKeys::add);

        for (ReportDatasetBinding binding : inputs.bindings().values()) {
            ReportDatasetContract contract = inputs.datasets().get(binding.datasetKey());
            Map<String, ReportValueType> fields = inputs.datasetFields().getOrDefault(
                    binding.datasetKey(), Map.of());
            if (contract != null && binding.maximumRows() > contract.maximumRows()) {
                issues.add(issue("REPORT_DATASET_ROW_LIMIT", binding.datasetKey(), List.of()));
            }
            for (String selectedField : binding.selectedFields()) {
                if (!fields.containsKey(selectedField)) {
                    issues.add(issue("REPORT_DATASET_SELECTED_FIELD_UNKNOWN",
                            binding.datasetKey() + "." + selectedField, List.of()));
                }
            }
            for (ReportDatasetOrder order : binding.orderBy()) {
                if (!binding.selectedFields().contains(order.fieldKey())) {
                    issues.add(issue("REPORT_DATASET_ORDER_FIELD", binding.datasetKey(), List.of()));
                }
            }
            if (orderedDatasetKeys.contains(binding.datasetKey())
                    && (binding.orderBy().isEmpty()
                    || !binding.uniqueLookupFields().contains(binding.orderBy().getLast().fieldKey()))) {
                issues.add(issue("REPORT_DATASET_NONDETERMINISTIC_ORDER",
                        binding.datasetKey(), List.of()));
            }
            ReportExpressionTypeChecker checker = new ReportExpressionTypeChecker(functions);
            ReportExpressionTypeChecker.TypingContext context = datasetParameterTypingContext(
                    definition, inputs);
            for (Map.Entry<String, ReportExpression> parameterBinding
                    : binding.parameterBindings().entrySet()) {
                ReportExpression expression = parameterBinding.getValue();
                if (!sourceSafe(expression)) {
                    issues.add(issue("REPORT_DATASET_PARAMETER_DEPENDENCY",
                            binding.datasetKey() + "." + parameterBinding.getKey(), List.of()));
                }
                checker.typeOf(expression, context, issues, dependencies,
                        binding.datasetKey() + "." + parameterBinding.getKey());
            }
        }
    }

    private static ReportExpressionTypeChecker.TypingContext datasetParameterTypingContext(
            ReportDefinitionPayload definition,
            ResolvedInputs inputs
    ) {
        Map<String, ReportValueType> parameters = definition.parameters().stream()
                .collect(Collectors.toMap(parameter -> parameter.parameterKey(),
                        parameter -> parameter.valueType(), (left, right) -> left, TreeMap::new));
        return new ReportExpressionTypeChecker.TypingContext(Map.of(), parameters,
                inputs.datasetFields(), inputs.metrics(), null, null, false,
                ReportFunctionScope.CELL);
    }

    private void validateRegions(
            ReportDefinitionPayload definition,
            ResolvedInputs inputs,
            List<ReportValidationIssue> issues
    ) {
        for (ReportRepeatRegion region : definition.workbook().sheets().stream()
                .flatMap(sheet -> sheet.repeatRegions().stream()).toList()) {
            ReportDatasetBinding binding = inputs.bindings().get(region.datasetKey());
            Map<String, ReportValueType> fields = inputs.datasetFields().getOrDefault(
                    region.datasetKey(), Map.of());
            if (binding == null) {
                issues.add(issue("REPORT_REPEAT_DATASET", region.regionKey(), List.of()));
                issues.add(issue("REPORT_REPEAT_ROW_KEY", region.regionKey(), List.of()));
                if (region.groupByField() != null) {
                    issues.add(issue("REPORT_GROUP_BY_FIELD", region.regionKey(), List.of()));
                }
                continue;
            }
            if (binding == null || region.rowKeyField() == null
                    || !binding.selectedFields().contains(region.rowKeyField())
                    || !binding.uniqueLookupFields().contains(region.rowKeyField())
                    || !fields.containsKey(region.rowKeyField())) {
                issues.add(issue("REPORT_REPEAT_ROW_KEY", region.regionKey(), List.of()));
            }
            if (region.groupByField() != null
                    && (!binding.selectedFields().contains(region.groupByField())
                    || !fields.containsKey(region.groupByField()))) {
                issues.add(issue("REPORT_GROUP_BY_FIELD", region.regionKey(), List.of()));
            }
        }
    }

    private void validateExpressionContracts(
            ReportDefinitionPayload definition,
            ResolvedInputs inputs,
            List<ReportValidationIssue> issues
    ) {
        for (ReportSheetDefinition sheet : definition.workbook().sheets()) {
            for (ReportCellDefinition cell : sheet.cells()) {
                if (cell.expression() == null) {
                    continue;
                }
                CellRegionContext regionContext = regionContext(sheet, cell);
                validateLookupContracts(cell.expression(), inputs, issues, cell.cellKey());
                validateAggregateScopes(cell.expression(), regionContext, issues, cell.cellKey());
            }
        }
    }

    private void validateLookupContracts(
            ReportExpression expression,
            ResolvedInputs inputs,
            List<ReportValidationIssue> issues,
            String location
    ) {
        if (expression instanceof ReportExpression.Lookup lookup) {
            ReportDatasetBinding binding = inputs.bindings().get(lookup.datasetKey());
            Map<String, ReportValueType> fields = inputs.datasetFields().getOrDefault(
                    lookup.datasetKey(), Map.of());
            if (!fields.containsKey(lookup.keyField())) {
                issues.add(issue("REPORT_LOOKUP_KEY_FIELD_UNKNOWN", location, List.of()));
            }
            if (!fields.containsKey(lookup.valueField())) {
                issues.add(issue("REPORT_LOOKUP_VALUE_FIELD_UNKNOWN", location, List.of()));
            }
            if (binding == null || !binding.selectedFields().contains(lookup.keyField())) {
                issues.add(issue("REPORT_LOOKUP_KEY_FIELD_NOT_SELECTED", location, List.of()));
            }
            if (binding == null || !binding.selectedFields().contains(lookup.valueField())) {
                issues.add(issue("REPORT_LOOKUP_VALUE_FIELD_NOT_SELECTED", location, List.of()));
            }
            if (binding == null || !binding.uniqueLookupFields().contains(lookup.keyField())) {
                issues.add(issue("REPORT_LOOKUP_KEY_NOT_UNIQUE", location, List.of()));
            }
        }
        forEachChild(expression, child -> validateLookupContracts(child, inputs, issues, location));
    }

    private void validateAggregateScopes(
            ReportExpression expression,
            CellRegionContext regionContext,
            List<ReportValidationIssue> issues,
            String location
    ) {
        if (expression instanceof ReportExpression.Aggregate aggregate
                && aggregate.scope() == ReportAggregateScope.CURRENT_GROUP) {
            if (regionContext.region() == null || regionContext.region().groupByField() == null) {
                issues.add(issue("REPORT_GROUP_BY_REQUIRED", location, List.of()));
            } else if (!regionContext.inItemBand()) {
                issues.add(issue("REPORT_CURRENT_GROUP_PLACEMENT_UNSUPPORTED", location, List.of()));
            }
        }
        forEachChild(expression, child -> validateAggregateScopes(child, regionContext, issues, location));
    }

    private ReportExpression rewrite(
            ReportExpression expression,
            ResolvedInputs inputs,
            ReportExpressionTypeChecker.TypingContext context,
            TreeMap<String, ReportPlanNode> nodes,
            SortedSet<ReportDependency> dependencies,
            List<ReportValidationIssue> issues,
            String owner,
            boolean allowFieldRefs
    ) {
        if (expression instanceof ReportExpression.Unary unary) {
            return new ReportExpression.Unary(unary.operator(), rewrite(unary.operand(), inputs,
                    context, nodes, dependencies, issues, owner, allowFieldRefs));
        }
        if (expression instanceof ReportExpression.Binary binary) {
            return new ReportExpression.Binary(binary.operator(),
                    rewrite(binary.left(), inputs, context, nodes, dependencies, issues,
                            owner, allowFieldRefs),
                    rewrite(binary.right(), inputs, context, nodes, dependencies, issues,
                            owner, allowFieldRefs));
        }
        if (expression instanceof ReportExpression.FunctionCall call) {
            ReportFunction function;
            try {
                function = functions.require(call.functionKey());
            } catch (RuntimeException exception) {
                return new ReportExpression.FunctionCall(call.functionKey(), call.arguments().stream()
                        .map(argument -> rewrite(argument, inputs, context, nodes, dependencies,
                                issues, owner, allowFieldRefs))
                        .toList());
            }
            if (function.kind() == ReportFunctionKind.AGGREGATE) {
                return rewriteAggregateFunction(call, inputs, context, nodes, dependencies,
                        issues, owner);
            }
            if (function.kind() == ReportFunctionKind.LOOKUP) {
                return rewriteLookupFunction(call, inputs, context, nodes, dependencies,
                        issues, owner);
            }
            return new ReportExpression.FunctionCall(call.functionKey(), call.arguments().stream()
                    .map(argument -> rewrite(argument, inputs, context, nodes, dependencies,
                            issues, owner, allowFieldRefs))
                    .toList());
        }
        if (expression instanceof ReportExpression.Conditional conditional) {
            return new ReportExpression.Conditional(
                    rewrite(conditional.condition(), inputs, context, nodes, dependencies,
                            issues, owner, allowFieldRefs),
                    rewrite(conditional.whenTrue(), inputs, context, nodes, dependencies,
                            issues, owner, allowFieldRefs),
                    rewrite(conditional.whenFalse(), inputs, context, nodes, dependencies,
                            issues, owner, allowFieldRefs));
        }
        if (expression instanceof ReportExpression.Lookup lookup) {
            return rewriteLookup(lookup, inputs, context, nodes, dependencies, issues, owner);
        }
        if (expression instanceof ReportExpression.Aggregate aggregate) {
            return rewriteAggregate(aggregate, inputs, context, nodes, dependencies, issues, owner);
        }
        if (expression instanceof ReportExpression.MetricRef metricRef) {
            ReportMetricContract metric = inputs.metrics().get(metricRef);
            if (metric == null) {
                return expression;
            }
            String datasetKey = datasetKeyForVersion(inputs.datasets(), metric.datasetVersionId());
            ReportExpression source = metric.sourceColumn() == null
                    ? new ReportExpression.Literal(ReportScalar.number("1"))
                    : new ReportExpression.DatasetFieldRef(datasetKey == null ? "dataset" : datasetKey,
                    metric.sourceColumn());
            ReportAggregateOperation operation = operation(metric.aggregation());
            String key = aggregateNodeKey("metric", Map.of(
                    "metricVersionId", metric.metricVersionId(),
                    "operation", operation,
                    "datasetVersionId", metric.datasetVersionId(),
                    "sourceColumn", metric.sourceColumn() == null ? "" : metric.sourceColumn()));
            List<String> dependencyKeys = datasetKey == null ? List.of() : List.of("dataset:" + datasetKey);
            nodes.putIfAbsent(key, new ReportPlanNode.AggregateNode(key, operation,
                    ReportAggregateScope.DATASET, datasetKey, null, source,
                    ReportExpressionTypeChecker.metricType(metric.resultType()), dependencyKeys));
            return new ReportExpression.NodeRef(key);
        }
        if (expression instanceof ReportExpression.DatasetFieldRef fieldRef && allowFieldRefs) {
            return new ReportExpression.RowFieldRef(fieldRef.fieldKey());
        }
        if (expression instanceof ReportExpression.DatasetFieldRef fieldRef) {
            ReportValueType sourceType = fieldType(context, fieldRef.datasetKey(), fieldRef.fieldKey());
            ReportAggregateOperation operation = sourceType == ReportValueType.NUMBER
                    ? ReportAggregateOperation.SUM : ReportAggregateOperation.MIN;
            String key = aggregateNodeKey("dataset-field", Map.of(
                    "datasetKey", fieldRef.datasetKey(),
                    "fieldKey", fieldRef.fieldKey(),
                    "operation", operation));
            ReportValueType valueType = aggregateValueType(operation, sourceType);
            nodes.putIfAbsent(key, new ReportPlanNode.AggregateNode(key, operation,
                    ReportAggregateScope.DATASET, fieldRef.datasetKey(), null, fieldRef, valueType,
                    List.of("dataset:" + fieldRef.datasetKey())));
            return new ReportExpression.NodeRef(key);
        }
        return expression;
    }

    private ReportExpression rewriteAggregateFunction(
            ReportExpression.FunctionCall call,
            ResolvedInputs inputs,
            ReportExpressionTypeChecker.TypingContext context,
            TreeMap<String, ReportPlanNode> nodes,
            SortedSet<ReportDependency> dependencies,
            List<ReportValidationIssue> issues,
            String owner
    ) {
        if (call.arguments().size() != 1) {
            issues.add(issue("REPORT_COMPILED_FUNCTION_ARGUMENTS", owner, List.of()));
            return call;
        }
        ReportAggregateOperation operation = switch (call.functionKey()) {
            case "SUM" -> ReportAggregateOperation.SUM;
            case "COUNT" -> ReportAggregateOperation.COUNT;
            case "COUNT_DISTINCT" -> ReportAggregateOperation.COUNT_DISTINCT;
            case "AVG" -> ReportAggregateOperation.AVG;
            default -> throw new IllegalArgumentException("unsupported aggregate function: "
                    + call.functionKey());
        };
        ReportAggregateScope scope = context.inItemBand()
                ? ReportAggregateScope.CURRENT_REGION : ReportAggregateScope.DATASET;
        return rewriteAggregate(new ReportExpression.Aggregate(operation, scope,
                call.arguments().getFirst()), inputs, context, nodes, dependencies, issues, owner);
    }

    private ReportExpression rewriteLookupFunction(
            ReportExpression.FunctionCall call,
            ResolvedInputs inputs,
            ReportExpressionTypeChecker.TypingContext context,
            TreeMap<String, ReportPlanNode> nodes,
            SortedSet<ReportDependency> dependencies,
            List<ReportValidationIssue> issues,
            String owner
    ) {
        if (call.arguments().size() != 4 && call.arguments().size() != 5) {
            issues.add(issue("REPORT_LOOKUP_FUNCTION_ARGUMENT", owner, List.of()));
            return call;
        }
        String datasetKey = literalText(call.arguments().get(0));
        String keyField = literalText(call.arguments().get(1));
        String valueField = literalText(call.arguments().get(2));
        if (datasetKey == null || keyField == null || valueField == null) {
            issues.add(issue("REPORT_LOOKUP_FUNCTION_ARGUMENT", owner, List.of()));
            return call;
        }
        try {
            ReportExpression.Lookup lookup = new ReportExpression.Lookup(datasetKey, keyField,
                    valueField, call.arguments().get(3),
                    call.arguments().size() == 5 ? call.arguments().get(4) : null);
            validateLookupContracts(lookup, inputs, issues, owner);
            return rewriteLookup(lookup, inputs, context, nodes, dependencies, issues, owner);
        } catch (IllegalArgumentException exception) {
            issues.add(issue("REPORT_LOOKUP_FUNCTION_ARGUMENT", owner, List.of()));
            return call;
        }
    }

    private ReportExpression rewriteLookup(
            ReportExpression.Lookup lookup,
            ResolvedInputs inputs,
            ReportExpressionTypeChecker.TypingContext context,
            TreeMap<String, ReportPlanNode> nodes,
            SortedSet<ReportDependency> dependencies,
            List<ReportValidationIssue> issues,
            String owner
    ) {
        String key = lookupNodeKey(lookup);
        nodes.putIfAbsent(key, new ReportPlanNode.LookupIndexNode(key, lookup.datasetKey(),
                lookup.keyField(), lookup.valueField(), List.of("dataset:" + lookup.datasetKey())));
        return new ReportExpression.IndexedLookup(key,
                rewrite(lookup.key(), inputs, context, nodes, dependencies, issues, owner, false),
                lookup.defaultValue() == null ? null : rewrite(lookup.defaultValue(), inputs,
                        context, nodes, dependencies, issues, owner, false));
    }

    private ReportExpression rewriteAggregate(
            ReportExpression.Aggregate aggregate,
            ResolvedInputs inputs,
            ReportExpressionTypeChecker.TypingContext context,
            TreeMap<String, ReportPlanNode> nodes,
            SortedSet<ReportDependency> dependencies,
            List<ReportValidationIssue> issues,
            String owner
    ) {
        Set<String> sourceDatasetKeys = sourceDatasetKeys(aggregate.expression(), context);
        if (sourceDatasetKeys.size() > 1) {
            issues.add(issue("REPORT_AGGREGATE_AMBIGUOUS_DATASET", owner, List.of()));
            return aggregate;
        }
        String regionKey = aggregate.scope() == ReportAggregateScope.DATASET
                ? null : context.currentRegionKey();
        if ((aggregate.scope() == ReportAggregateScope.DATASET && sourceDatasetKeys.isEmpty())
                || (aggregate.scope() != ReportAggregateScope.DATASET && regionKey == null)) {
            issues.add(issue("REPORT_AGGREGATE_ROW_SOURCE_REQUIRED", owner, List.of()));
            return aggregate;
        }
        String datasetKey = sourceDatasetKeys.stream().findFirst()
                .orElse(context.currentDatasetKey());
        ReportExpression source = rewrite(aggregate.expression(), inputs, context, nodes,
                dependencies, issues, owner, true);
        ReportValueType sourceType = new ReportExpressionTypeChecker(functions).typeOf(
                aggregate.expression(), context, issues, dependencies, owner);
        ReportValueType valueType = aggregateValueType(aggregate.operation(), sourceType);
        List<String> dependencyKeys = aggregateDependencies(
                aggregate.scope(), datasetKey, regionKey, source);
        if (!hasRequiredAggregateRowSource(
                aggregate.scope(), datasetKey, regionKey, dependencyKeys)) {
            issues.add(issue("REPORT_AGGREGATE_ROW_SOURCE_REQUIRED", owner, List.of()));
            return aggregate;
        }
        String key = aggregateNodeKey("aggregate", Map.of(
                "operation", aggregate.operation(),
                "scope", aggregate.scope(),
                "datasetKey", datasetKey == null ? "" : datasetKey,
                "regionKey", regionKey == null ? "" : regionKey,
                "expression", source));
        nodes.putIfAbsent(key, new ReportPlanNode.AggregateNode(key, aggregate.operation(),
                aggregate.scope(), datasetKey, regionKey, source, valueType,
                dependencyKeys));
        return new ReportExpression.NodeRef(key);
    }

    private static List<String> aggregateDependencies(
            ReportAggregateScope scope,
            String datasetKey,
            String regionKey,
            ReportExpression expression
    ) {
        TreeSet<String> dependencies = new TreeSet<>(expressionDependencies(expression));
        if (scope == ReportAggregateScope.DATASET && datasetKey != null) {
            dependencies.add("dataset:" + datasetKey);
        } else if (scope != ReportAggregateScope.DATASET && regionKey != null) {
            dependencies.add("rowmap:" + regionKey);
        }
        return List.copyOf(dependencies);
    }

    private static boolean hasRequiredAggregateRowSource(
            ReportAggregateScope scope,
            String datasetKey,
            String regionKey,
            List<String> dependencyKeys
    ) {
        long datasetSources = dependencyKeys.stream()
                .filter(dependency -> dependency.startsWith("dataset:"))
                .count();
        long rowMapSources = dependencyKeys.stream()
                .filter(dependency -> dependency.startsWith("rowmap:"))
                .count();
        if (scope == ReportAggregateScope.DATASET) {
            return datasetKey != null
                    && regionKey == null
                    && datasetSources == 1
                    && rowMapSources == 0
                    && dependencyKeys.contains("dataset:" + datasetKey);
        }
        return regionKey != null
                && datasetSources == 0
                && rowMapSources == 1
                && dependencyKeys.contains("rowmap:" + regionKey);
    }

    private String aggregateNodeKey(String kind, Map<String, Object> parts) {
        return "aggregate_" + digests.compiledPlanDigest(canonicalJson.write(Map.of(
                "kind", kind, "parts", parts))).substring(0, 16);
    }

    private String lookupNodeKey(ReportExpression.Lookup lookup) {
        return "lookup_" + digests.compiledPlanDigest(canonicalJson.write(Map.of(
                "datasetKey", lookup.datasetKey(),
                "keyField", lookup.keyField(),
                "valueField", lookup.valueField()))).substring(0, 16);
    }

    private ReportExpressionTypeChecker.TypingContext typingContext(
            Map<String, ReportValueType> cells,
            Map<String, ReportValueType> parameters,
            ResolvedInputs inputs,
            CellRegionContext regionContext
    ) {
        return new ReportExpressionTypeChecker.TypingContext(cells, parameters,
                inputs.datasetFields(), inputs.metrics(),
                regionContext.region() == null ? null : regionContext.region().regionKey(),
                regionContext.region() == null ? null : regionContext.region().datasetKey(),
                regionContext.inItemBand(), regionContext.inItemBand()
                ? ReportFunctionScope.ROW : ReportFunctionScope.CELL);
    }

    private static CellRegionContext regionContext(ReportSheetDefinition sheet, ReportCellDefinition cell) {
        for (ReportRepeatRegion region : sheet.repeatRegions()) {
            int row = cell.position().rowIndex();
            if (row >= region.startRowIndex() && row <= region.endRowIndex()
                    && region.containsColumn(cell.position().columnIndex())) {
                boolean inItemBand = (row >= region.itemBand().startRowIndex()
                        && row <= region.itemBand().endRowIndex()) || region.isGroupBandRow(row);
                return new CellRegionContext(region, inItemBand);
            }
        }
        return new CellRegionContext(null, false);
    }

    private static Set<String> sourceDatasetKeys(
            ReportExpression expression,
            ReportExpressionTypeChecker.TypingContext context
    ) {
        TreeSet<String> keys = new TreeSet<>();
        collectSourceDatasetKeys(expression, context, keys);
        return keys;
    }

    private static void collectSourceDatasetKeys(
            ReportExpression expression,
            ReportExpressionTypeChecker.TypingContext context,
            Set<String> keys
    ) {
        if (expression instanceof ReportExpression.DatasetFieldRef ref) {
            keys.add(ref.datasetKey());
            return;
        }
        if (expression instanceof ReportExpression.RowFieldRef && context.currentDatasetKey() != null) {
            keys.add(context.currentDatasetKey());
            return;
        }
        if (expression instanceof ReportExpression.Lookup lookup) {
            keys.add(lookup.datasetKey());
        }
        if (expression instanceof ReportExpression.FunctionCall call
                && "LOOKUP".equals(call.functionKey())
                && call.arguments().size() >= 4) {
            String datasetKey = literalText(call.arguments().get(0));
            if (datasetKey != null) {
                keys.add(datasetKey);
            }
        }
        forEachChild(expression, child -> collectSourceDatasetKeys(child, context, keys));
    }

    private static ReportValueType fieldType(
            ReportExpressionTypeChecker.TypingContext context,
            String datasetKey,
            String fieldKey
    ) {
        return context.datasetFields().getOrDefault(datasetKey, Map.of())
                .getOrDefault(fieldKey, ReportValueType.ERROR);
    }

    private static ReportValueType aggregateValueType(
            ReportAggregateOperation operation,
            ReportValueType sourceType
    ) {
        return switch (operation) {
            case COUNT, COUNT_DISTINCT -> ReportValueType.NUMBER;
            case SUM, AVG -> sourceType == ReportValueType.NUMBER
                    ? ReportValueType.NUMBER : ReportValueType.ERROR;
            case MIN, MAX -> sourceType;
        };
    }

    private static ReportAggregateOperation operation(MetricAggregation aggregation) {
        return switch (aggregation) {
            case SUM -> ReportAggregateOperation.SUM;
            case COUNT_ROWS, COUNT -> ReportAggregateOperation.COUNT;
            case COUNT_DISTINCT -> ReportAggregateOperation.COUNT_DISTINCT;
            case AVG -> ReportAggregateOperation.AVG;
            case MIN -> ReportAggregateOperation.MIN;
            case MAX -> ReportAggregateOperation.MAX;
        };
    }

    private static String datasetKeyForVersion(
            Map<String, ReportDatasetContract> datasets,
            Long datasetVersionId
    ) {
        return datasets.entrySet().stream()
                .filter(entry -> entry.getValue().datasetVersionId().equals(datasetVersionId))
                .map(Map.Entry::getKey)
                .findFirst()
                .orElse(null);
    }

    private static void addStaticCellDependencyNodes(
            ReportDefinitionPayload definition,
            TreeMap<String, ReportPlanNode> nodes,
            List<ReportValidationIssue> issues
    ) {
        Map<String, ReportCellDefinition> cellsByKey = cellDefinitionsByKey(definition);
        TreeSet<String> requiredCellNodeKeys = nodes.values().stream()
                .flatMap(node -> node.dependencyKeys().stream())
                .filter(dependency -> dependency.startsWith("cell:"))
                .collect(Collectors.toCollection(TreeSet::new));
        for (String nodeKey : requiredCellNodeKeys) {
            if (nodes.containsKey(nodeKey)) {
                continue;
            }
            String cellKey = nodeKey.substring("cell:".length());
            ReportCellDefinition cell = cellsByKey.get(cellKey);
            if (cell == null) {
                issues.add(issue("REPORT_UNKNOWN_CELL", cellKey, List.of()));
                continue;
            }
            ReportScalar value = staticCellValue(cell);
            if (value == null) {
                issues.add(issue("REPORT_CELL_SOURCE_UNSUPPORTED", cellKey,
                        List.of(cell.kind().name())));
                continue;
            }
            nodes.put(nodeKey, new ReportPlanNode.FormulaNode(
                    nodeKey, cell.cellKey(), new ReportExpression.Literal(value),
                    cell.valueType(), List.of()));
        }
    }

    private static Map<String, ReportCellDefinition> cellDefinitionsByKey(
            ReportDefinitionPayload definition
    ) {
        return definition.workbook().sheets().stream()
                .flatMap(sheet -> sheet.cells().stream())
                .collect(Collectors.toMap(ReportCellDefinition::cellKey,
                        cell -> cell, (left, right) -> left, TreeMap::new));
    }

    private static ReportScalar staticCellValue(ReportCellDefinition cell) {
        if (cell.kind() == ReportCellKind.VALUE) {
            return cell.literal();
        }
        if (cell.kind() == ReportCellKind.LABEL) {
            if (cell.literal() != null) {
                return cell.literal();
            }
            return cell.label() == null ? ReportScalar.nullValue() : ReportScalar.text(cell.label());
        }
        return null;
    }

    private List<String> slotDependencies(ReportDefinitionPayload definition, ReportResultSlot slot) {
        return switch (slot.type()) {
            case SCALAR -> List.of("cell:" + slot.cellKey());
            case TABLE -> {
                if (slot.datasetKey() != null) {
                    yield List.of("dataset:" + slot.datasetKey());
                }
                if (slot.regionKey() != null) {
                    yield List.of("rowmap:" + slot.regionKey());
                }
                yield List.of("slot:" + slot.sourceSlotKey());
            }
            case CELL_RANGE -> cellRangeDependencies(definition, slot);
            case CHART -> List.of("slot:" + slot.chartSpec().tableSlotKey());
        };
    }

    private static List<String> cellRangeDependencies(ReportDefinitionPayload definition, ReportResultSlot slot) {
        ReportCellDefinition start = cell(definition, slot.startCellKey());
        ReportCellDefinition end = cell(definition, slot.endCellKey());
        if (start == null || end == null || !start.position().sheetKey().equals(end.position().sheetKey())) {
            return List.of();
        }
        int firstRow = Math.min(start.position().rowIndex(), end.position().rowIndex());
        int lastRow = Math.max(start.position().rowIndex(), end.position().rowIndex());
        int firstColumn = Math.min(start.position().columnIndex(), end.position().columnIndex());
        int lastColumn = Math.max(start.position().columnIndex(), end.position().columnIndex());
        return definition.workbook().sheets().stream()
                .filter(sheet -> sheet.sheetKey().equals(start.position().sheetKey()))
                .flatMap(sheet -> sheet.cells().stream())
                .filter(cell -> cell.kind() == ReportCellKind.FORMULA)
                .filter(cell -> {
                    int row = cell.position().rowIndex();
                    int column = cell.position().columnIndex();
                    return row >= firstRow && row <= lastRow
                            && column >= firstColumn && column <= lastColumn;
                })
                .sorted(Comparator
                        .comparing((ReportCellDefinition cell) -> cell.position().rowIndex())
                        .thenComparing(cell -> cell.position().columnIndex())
                        .thenComparing(ReportCellDefinition::cellKey))
                .map(cell -> "cell:" + cell.cellKey())
                .toList();
    }

    private static void validateResultSlots(
            ReportDefinitionPayload definition,
            List<ReportValidationIssue> issues
    ) {
        for (ReportResultSlot slot : definition.resultSlots()) {
            if (slot.type() != ReportSlotType.CELL_RANGE) {
                continue;
            }
            ReportCellDefinition start = cell(definition, slot.startCellKey());
            ReportCellDefinition end = cell(definition, slot.endCellKey());
            if (start != null && end != null
                    && !start.position().sheetKey().equals(end.position().sheetKey())) {
                issues.add(issue(
                        "REPORT_SLOT_RANGE_SHEET",
                        "resultSlots/" + slot.slotKey() + "/endCellKey",
                        List.of("resultSlots", slot.slotKey(), "endCellKey")));
            }
        }
    }

    private static ReportCellDefinition cell(ReportDefinitionPayload definition, String cellKey) {
        return definition.workbook().sheets().stream()
                .flatMap(sheet -> sheet.cells().stream())
                .filter(cell -> cell.cellKey().equals(cellKey))
                .findFirst()
                .orElse(null);
    }

    private boolean sourceSafe(ReportExpression expression) {
        if (expression instanceof ReportExpression.Literal
                || expression instanceof ReportExpression.ParameterRef) {
            return true;
        }
        if (expression instanceof ReportExpression.Unary unary) {
            return sourceSafe(unary.operand());
        }
        if (expression instanceof ReportExpression.Binary binary) {
            return sourceSafe(binary.left()) && sourceSafe(binary.right());
        }
        if (expression instanceof ReportExpression.Conditional conditional) {
            return sourceSafe(conditional.condition()) && sourceSafe(conditional.whenTrue())
                    && sourceSafe(conditional.whenFalse());
        }
        if (expression instanceof ReportExpression.FunctionCall call) {
            try {
                ReportFunction function = functions.require(call.functionKey());
                return (function.kind() == ReportFunctionKind.SCALAR
                        || function.kind() == ReportFunctionKind.SCALAR_AND_AGGREGATE)
                        && function.deterministic()
                        && call.arguments().stream().allMatch(this::sourceSafe);
            } catch (RuntimeException ignored) {
                return false;
            }
        }
        return false;
    }

    private static void collectMetricRefs(
            ReportDefinitionPayload definition,
            SortedMap<MetricSelector, ReportExpression.MetricRef> refs
    ) {
        definition.datasets().forEach(binding -> binding.parameterBindings().values()
                .forEach(expression -> collectMetricRefs(expression, refs)));
        definition.workbook().sheets().forEach(sheet -> sheet.cells().forEach(cell -> {
            if (cell.expression() != null) {
                collectMetricRefs(cell.expression(), refs);
            }
        }));
    }

    private static void collectMetricRefs(
            ReportExpression expression,
            SortedMap<MetricSelector, ReportExpression.MetricRef> refs
    ) {
        if (expression instanceof ReportExpression.MetricRef ref) {
            refs.put(new MetricSelector(ref.metricId(), ref.metricVersionId()), ref);
        }
        forEachChild(expression, child -> collectMetricRefs(child, refs));
    }

    private static List<String> parameterDependencies(
            java.util.Collection<ReportExpression> expressions
    ) {
        TreeSet<String> dependencies = new TreeSet<>();
        expressions.forEach(expression -> collectParameterDependencies(expression, dependencies));
        return List.copyOf(dependencies);
    }

    private static void collectParameterDependencies(
            ReportExpression expression,
            Set<String> dependencies
    ) {
        if (expression instanceof ReportExpression.ParameterRef ref) {
            dependencies.add("parameter:" + ref.parameterKey());
        }
        forEachChild(expression, child -> collectParameterDependencies(child, dependencies));
    }

    private static void validateGroupBandExpression(ReportExpression expression, ReportRepeatRegion region,
                                                   ReportSheetDefinition sheet, boolean inAggregate,
                                                   List<ReportValidationIssue> issues, String location) {
        if (expression instanceof ReportExpression.RowFieldRef ref && !inAggregate
                && !ref.fieldKey().equals(region.groupByField())) {
            issues.add(issue("REPORT_GROUP_FIELD_SCOPE", location, List.of()));
        }
        if (expression instanceof ReportExpression.CellRef ref) {
            sheet.cells().stream().filter(cell -> cell.cellKey().equals(ref.cellKey()))
                    .filter(cell -> cell.position().rowIndex() >= region.itemBand().startRowIndex()
                            && cell.position().rowIndex() <= region.itemBand().endRowIndex()
                            && region.containsColumn(cell.position().columnIndex()))
                    .findAny().ifPresent(cell -> issues.add(issue("REPORT_GROUP_FIELD_SCOPE", location, List.of())));
        }
        boolean aggregate = inAggregate || expression instanceof ReportExpression.Aggregate;
        forEachChild(expression, child -> validateGroupBandExpression(child, region, sheet, aggregate, issues, location));
    }

    private static void validatePublishedFormats(ReportDefinitionPayload definition, List<ReportValidationIssue> issues) {
        Set<String> numberFormats = Set.of("0", "0.00", "#,##0.00", "#,##0.00;[Red](#,##0.00);\"—\"");
        for (ReportSheetDefinition sheet : definition.workbook().sheets()) {
            for (ReportCellDefinition cell : sheet.cells()) {
                String number = cell.style().numberFormat();
                String date = cell.style().dateFormat();
                if ((number != null && !number.isBlank() && !numberFormats.contains(number))
                        || (date != null && !date.isBlank() && !date.equals("yyyy-MM-dd"))) {
                    issues.add(issue("REPORT_UNSUPPORTED_DISPLAY_FORMAT", cell.cellKey(), List.of()));
                }
            }
        }
    }

    private static void validateRowFilter(ReportExpression expression, String regionKey,
                                          ReportDatasetBinding binding, List<ReportValidationIssue> issues) {
        if (!(expression instanceof ReportExpression.Literal
                || expression instanceof ReportExpression.ParameterRef
                || expression instanceof ReportExpression.RowFieldRef
                || expression instanceof ReportExpression.Unary
                || expression instanceof ReportExpression.Binary
                || expression instanceof ReportExpression.Conditional
                || expression instanceof ReportExpression.FunctionCall)) {
            issues.add(issue("REPORT_ROW_FILTER_SCOPE", regionKey, List.of()));
        }
        if (expression instanceof ReportExpression.RowFieldRef ref
                && (binding == null || !binding.selectedFields().contains(ref.fieldKey()))) {
            issues.add(issue("REPORT_ROW_FILTER_FIELD_NOT_SELECTED", regionKey, List.of()));
        }
        if (expression instanceof ReportExpression.FunctionCall call
                && Set.of("SUM", "COUNT", "COUNT_DISTINCT", "AVG", "MIN", "MAX", "LOOKUP")
                .contains(call.functionKey())) {
            issues.add(issue("REPORT_ROW_FILTER_SCOPE", regionKey, List.of()));
        }
        forEachChild(expression, child -> validateRowFilter(child, regionKey, binding, issues));
    }

    private static List<String> expressionDependencies(ReportExpression expression) {
        TreeSet<String> result = new TreeSet<>();
        collectDependencies(expression, result);
        return List.copyOf(result);
    }

    private static void collectDependencies(ReportExpression expression, Set<String> result) {
        if (expression instanceof ReportExpression.CellRef ref) {
            result.add("cell:" + ref.cellKey());
        } else if (expression instanceof ReportExpression.NodeRef ref) {
            result.add(ref.nodeKey());
        } else if (expression instanceof ReportExpression.IndexedLookup lookup) {
            result.add(lookup.indexKey());
            collectDependencies(lookup.key(), result);
            if (lookup.defaultValue() != null) {
                collectDependencies(lookup.defaultValue(), result);
            }
        } else {
            forEachChild(expression, child -> collectDependencies(child, result));
        }
    }

    private static String literalText(ReportExpression expression) {
        if (expression instanceof ReportExpression.Literal literal
                && literal.value() instanceof ReportScalar.TextValue text) {
            return text.value();
        }
        return null;
    }

    private static void forEachChild(ReportExpression expression, java.util.function.Consumer<ReportExpression> consumer) {
        if (expression instanceof ReportExpression.Unary unary) {
            consumer.accept(unary.operand());
        } else if (expression instanceof ReportExpression.Binary binary) {
            consumer.accept(binary.left());
            consumer.accept(binary.right());
        } else if (expression instanceof ReportExpression.FunctionCall call) {
            call.arguments().forEach(consumer);
        } else if (expression instanceof ReportExpression.Conditional conditional) {
            consumer.accept(conditional.condition());
            consumer.accept(conditional.whenTrue());
            consumer.accept(conditional.whenFalse());
        } else if (expression instanceof ReportExpression.Aggregate aggregate) {
            consumer.accept(aggregate.expression());
        } else if (expression instanceof ReportExpression.Lookup lookup) {
            consumer.accept(lookup.key());
            if (lookup.defaultValue() != null) {
                consumer.accept(lookup.defaultValue());
            }
        } else if (expression instanceof ReportExpression.IndexedLookup lookup) {
            consumer.accept(lookup.key());
            if (lookup.defaultValue() != null) {
                consumer.accept(lookup.defaultValue());
            }
        }
    }

    private ReportCompilationResult invalid(
            String definitionDigest,
            SortedSet<ReportDependency> dependencies,
            List<ReportValidationIssue> issues
    ) {
        List<ReportValidationIssue> sorted = issues.stream().sorted().toList();
        int maximum = properties.getLimits().getMaximumValidationIssues();
        if (sorted.size() > maximum) {
            ReportValidationIssue limitIssue = issue("REPORT_VALIDATION_LIMIT_EXCEEDED",
                    "validation", List.of());
            List<ReportValidationIssue> capped = new ArrayList<>(
                    sorted.stream().limit(Math.max(0, maximum - 1)).toList());
            capped.add(limitIssue);
            sorted = capped.stream().sorted().toList();
        }
        return new ReportCompilationResult(null, definitionDigest, null,
                List.copyOf(dependencies), sorted);
    }

    private static ReportValidationIssue issue(String code, String location, List<String> path) {
        return new ReportValidationIssue(code, code, location, path);
    }

    private record ResolvedInputs(
            SortedMap<String, ReportDatasetBinding> bindings,
            SortedMap<String, ReportDatasetContract> datasets,
            SortedMap<String, Map<String, ReportValueType>> datasetFields,
            Map<ReportExpression.MetricRef, ReportMetricContract> metrics
    ) {
        private ResolvedInputs {
            bindings = new TreeMap<>(bindings);
            datasets = new TreeMap<>(datasets);
            datasetFields = new TreeMap<>(datasetFields);
            metrics = Map.copyOf(metrics);
        }
    }

    private record CellRegionContext(ReportRepeatRegion region, boolean inItemBand) {
    }

    private record DatasetLockTarget(
            String datasetKey,
            ReportDatasetBinding binding,
            Long datasetId
    ) implements Comparable<DatasetLockTarget> {
        @Override
        public int compareTo(DatasetLockTarget other) {
            int idComparison = Long.compare(datasetId, other.datasetId);
            return idComparison != 0 ? idComparison : datasetKey.compareTo(other.datasetKey);
        }
    }

    private record MetricLockTarget(
            ReportExpression.MetricRef ref,
            Long metricId
    ) implements Comparable<MetricLockTarget> {
        @Override
        public int compareTo(MetricLockTarget other) {
            int idComparison = Long.compare(metricId, other.metricId);
            return idComparison != 0 ? idComparison
                    : new MetricSelector(ref.metricId(), ref.metricVersionId())
                    .compareTo(new MetricSelector(other.ref.metricId(), other.ref.metricVersionId()));
        }
    }

    private record MetricSelector(Long metricId, Long metricVersionId) implements Comparable<MetricSelector> {
        @Override
        public int compareTo(MetricSelector other) {
            return resourceKey().compareTo(other.resourceKey());
        }

        private String resourceKey() {
            return metricVersionId == null
                    ? "metric:" + metricId
                    : "metricVersion:" + metricVersionId;
        }
    }
}
