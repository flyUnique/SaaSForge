package io.saasforge.ledger.core;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.ledger.core.LedgerModel.EvidenceRef;
import io.saasforge.ledger.core.LedgerModel.Lineage;
import io.saasforge.ledger.core.LedgerModel.Page;
import io.saasforge.ledger.core.LedgerModel.ResultRow;
import io.saasforge.ledger.core.LedgerModel.Snapshot;
import io.saasforge.ledger.core.LedgerModel.View;
import io.saasforge.ledger.port.LedgerEvidenceResolver;
import io.saasforge.ledger.port.LedgerSource;
import io.saasforge.ledger.port.LedgerStore;
import io.saasforge.reporting.application.common.ReportSecurityDigests;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.domain.formula.ReportRow;
import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Supplier;

public final class LedgerService {
    private final Map<String, LedgerDefinition> definitions;
    private final Map<String, LedgerSource> sources;
    private final Map<String, LedgerEvidenceResolver> resolvers;
    private final LedgerStore store;
    private final Clock clock;
    private final Supplier<Long> ids;
    private final int maximumRows;
    private final int maximumBytes;
    private final int retentionHours;
    private final ReportCanonicalJson json = new ReportCanonicalJson();
    private final ReportSecurityDigests security = new ReportSecurityDigests(json);

    public LedgerService(List<LedgerDefinition> definitions, List<LedgerSource> sources,
                         List<LedgerEvidenceResolver> resolvers, LedgerStore store, Clock clock,
                         Supplier<Long> ids, int maximumRows, int maximumBytes, int retentionHours) {
        this.definitions = registry(definitions, d -> key(d.appCode(), d.code(), d.version()));
        this.sources = registry(sources, LedgerSource::key);
        this.resolvers = registry(resolvers, LedgerEvidenceResolver::key);
        this.store = Objects.requireNonNull(store); this.clock = Objects.requireNonNull(clock); this.ids = Objects.requireNonNull(ids);
        if (maximumRows < 1 || maximumRows > 10000 || maximumBytes < 1024 || maximumBytes > 8 * 1024 * 1024
                || retentionHours < 1 || retentionHours > 168) throw LedgerErrors.invalid("LEDGER_LIMIT_INVALID");
        this.maximumRows = maximumRows; this.maximumBytes = maximumBytes; this.retentionHours = retentionHours;
    }

    public List<LedgerDefinition> catalog(SecurityContext context) {
        require(context, "ledger:query:read");
        return definitions.values().stream().filter(d -> d.appCode().equals(context.appCode()) && sources.containsKey(d.sourceKey())).toList();
    }

    public Page query(SecurityContext context, String code, String version, Map<String, ReportScalar> parameters,
                      List<String> groupBy, String idempotencyKey) {
        require(context, "ledger:query:run");
        require(context, "ledger:query:read");
        var definition = definition(context, code, version);
        LedgerDefinition.text(idempotencyKey, 128);
        validateQuery(definition, parameters, groupBy);
        String requestDigest = digest(Map.of("definition", definition, "parameters", parameters, "groupBy", groupBy));
        var previous = store.findRequest(context.appId(), context.tenantId(), context.actor().actorId(), idempotencyKey);
        Snapshot snapshot;
        if (previous.isPresent()) {
            snapshot = previous.get();
        } else {
            var source = source(definition);
            source.authorize(context, definition, parameters);
            var loaded = source.load(context, definition, Map.copyOf(parameters), maximumRows);
            validateRows(definition, loaded.rows());
            var now = clock.instant();
            snapshot = new Snapshot(ids.get(), context.appId(), context.tenantId(), context.actor().actorId(),
                    context.sessionId(), definition, parameters, groupBy, loaded.rows(), loaded.sourceStamp(),
                    loaded.refreshedAt(), now, now.plus(Duration.ofHours(retentionHours)),
                    security.securityContext(context), security.dataScope(context), requestDigest, idempotencyKey);
            if (json.write(snapshot).getBytes(StandardCharsets.UTF_8).length > maximumBytes) throw LedgerErrors.invalid("LEDGER_SNAPSHOT_TOO_LARGE");
            snapshot = store.save(snapshot);
        }
        if (!snapshot.requestDigest().equals(requestDigest)) throw LedgerErrors.conflict();
        authorize(context, snapshot);
        var view = store.saveView(new View(ids.get(), snapshot.id(), snapshot.appId(), snapshot.tenantId(), snapshot.requestedBy(), List.of(), clock.instant()));
        return page(snapshot, view, 1, 20);
    }

    public Page view(SecurityContext context, Long viewId, int pageNo, int pageSize) {
        var loaded = load(context, viewId);
        return page(loaded.snapshot(), loaded.view(), pageNo, pageSize);
    }

    public Page drill(SecurityContext context, Long viewId, String rowKey) {
        var loaded = load(context, viewId);
        var row = row(loaded, rowKey);
        if (!row.drillable()) throw LedgerErrors.invalid("LEDGER_DRILL_UNAVAILABLE");
        var path = new ArrayList<>(loaded.view().path());
        path.add(row.values().get(loaded.snapshot().groupBy().get(path.size())));
        var view = store.saveView(new View(ids.get(), loaded.snapshot().id(), loaded.snapshot().appId(), loaded.snapshot().tenantId(), loaded.snapshot().requestedBy(), path, clock.instant()));
        return page(loaded.snapshot(), view, 1, 20);
    }

    public Lineage lineage(SecurityContext context, Long viewId, String rowKey) {
        require(context, "ledger:lineage:read");
        var loaded = load(context, viewId);
        var row = row(loaded, rowKey);
        var mapping = loaded.snapshot().definition().sourceMapping();
        if (!row.traceable() || mapping == null) throw LedgerErrors.invalid("LEDGER_LINEAGE_UNAVAILABLE");
        var resolver = resolvers.get(mapping.resolverKey());
        var ref = new EvidenceRef(mapping.objectType(), textValue(row.values().get(mapping.idField())),
                textValue(row.values().get(mapping.versionField())));
        if (!resolver.canRead(context, ref)) throw LedgerErrors.denied();
        var graph = resolver.resolve(context, ref, 50);
        if (!ref.equals(graph.root()) || graph.nodes().size() > 50 || graph.edges().size() > 100) {
            throw LedgerErrors.invalid("LEDGER_LINEAGE_INVALID");
        }
        var all = new HashSet<EvidenceRef>();
        for (var node : graph.nodes()) if (!all.add(node.reference())) throw LedgerErrors.invalid("LEDGER_LINEAGE_INVALID");
        if (!all.contains(ref) || graph.edges().stream().anyMatch(e -> !all.contains(e.from()) || !all.contains(e.to()))) {
            throw LedgerErrors.invalid("LEDGER_LINEAGE_INVALID");
        }
        var nodes = graph.nodes().stream().filter(n -> resolver.canRead(context, n.reference())).toList();
        var visible = new HashSet<>(nodes.stream().map(LedgerModel.EvidenceNode::reference).toList());
        if (!visible.contains(ref)) throw LedgerErrors.denied();
        return new Lineage(ref, nodes, graph.edges().stream().filter(e -> visible.contains(e.from()) && visible.contains(e.to())).toList(),
                graph.truncated());
    }

    private LoadedView load(SecurityContext context, Long viewId) {
        require(context, "ledger:query:read");
        if (viewId == null || viewId <= 0) throw LedgerErrors.unavailable();
        var view = store.view(context.appId(), context.tenantId(), context.actor().actorId(), viewId).orElseThrow(LedgerErrors::unavailable);
        var snapshot = store.snapshot(context.appId(), context.tenantId(), context.actor().actorId(), view.snapshotId()).orElseThrow(LedgerErrors::unavailable);
        authorize(context, snapshot);
        return new LoadedView(snapshot, view);
    }

    private void authorize(SecurityContext context, Snapshot snapshot) {
        if (snapshot.appId() != context.appId() || snapshot.tenantId() != context.tenantId()
                || snapshot.requestedBy() != context.actor().actorId() || !clock.instant().isBefore(snapshot.expiresAt())
                || !security.securityContext(context).equals(snapshot.securityDigest())
                || !security.dataScope(context).equals(snapshot.dataScopeDigest())) throw LedgerErrors.unavailable();
        var current = definition(context, snapshot.definition().code(), snapshot.definition().version());
        if (!current.equals(snapshot.definition())) throw LedgerErrors.invalid("LEDGER_DEFINITION_CHANGED");
        source(current).authorizeSnapshot(context, current, snapshot.parameters(), snapshot.sourceStamp());
    }

    private Page page(Snapshot snapshot, View view, int pageNo, int pageSize) {
        if (pageNo < 1 || pageSize < 1 || pageSize > 100 || (long) (pageNo - 1) * pageSize > Integer.MAX_VALUE) {
            throw LedgerErrors.invalid("LEDGER_PAGE_INVALID");
        }
        var selected = LedgerProjection.select(snapshot, view);
        var rows = LedgerProjection.rows(snapshot, view, selected, traceable(snapshot));
        int from = (int) Math.min((long) (pageNo - 1) * pageSize, rows.size());
        return new Page(view.id(), snapshot.id(), snapshot.definition(), snapshot.groupBy(), view.path(),
                rows.subList(from, Math.min(from + pageSize, rows.size())), LedgerProjection.metrics(snapshot.definition(), selected),
                rows.size(), pageNo, pageSize, snapshot.refreshedAt(), snapshot.expiresAt());
    }

    private ResultRow row(LoadedView loaded, String key) {
        if (key == null || !key.matches("[rg][0-9]{1,5}")) throw LedgerErrors.invalid("LEDGER_ROW_UNAVAILABLE");
        return LedgerProjection.rows(loaded.snapshot(), loaded.view(), LedgerProjection.select(loaded.snapshot(), loaded.view()),
                traceable(loaded.snapshot())).stream().filter(r -> r.key().equals(key)).findFirst()
                .orElseThrow(() -> LedgerErrors.invalid("LEDGER_ROW_UNAVAILABLE"));
    }

    private boolean traceable(Snapshot snapshot) {
        var mapping = snapshot.definition().sourceMapping();
        return mapping != null && resolvers.containsKey(mapping.resolverKey());
    }

    private void validateRows(LedgerDefinition definition, List<ReportRow> rows) {
        if (rows.size() > maximumRows) throw LedgerErrors.invalid("LEDGER_ROW_LIMIT");
        var fields = new HashSet<>(definition.columns().stream().map(c -> c.columnKey()).toList());
        var identities = new HashSet<String>();
        for (var row : rows) {
            if (!fields.equals(row.values().keySet())) throw LedgerErrors.invalid("LEDGER_SOURCE_INVALID");
            for (var column : definition.columns()) {
                var value = row.values().get(column.columnKey());
                if (!(value instanceof ReportScalar.NullValue) && value.type() != column.valueType()) throw LedgerErrors.invalid("LEDGER_SOURCE_INVALID");
                validateScalar(value);
            }
            String id = textValue(row.values().get(definition.rowKeyField()));
            if (id.isBlank() || id.length() > 256 || !identities.add(id)) throw LedgerErrors.invalid("LEDGER_SOURCE_INVALID");
            if (definition.sourceMapping() != null) {
                var mapping = definition.sourceMapping();
                new EvidenceRef(mapping.objectType(), textValue(row.values().get(mapping.idField())), textValue(row.values().get(mapping.versionField())));
            }
        }
    }

    private static void validateQuery(LedgerDefinition definition, Map<String, ReportScalar> parameters, List<String> groupBy) {
        if (parameters == null || groupBy == null || parameters.size() > 32 || groupBy.size() > 8
                || new HashSet<>(groupBy).size() != groupBy.size() || !definition.dimensions().containsAll(groupBy)) {
            throw LedgerErrors.invalid("LEDGER_QUERY_INVALID");
        }
        parameters.forEach((key, value) -> {
            if (!definition.parameters().containsKey(key) || value == null
                    || (!(value instanceof ReportScalar.NullValue) && definition.parameters().get(key) != value.type())) {
                throw LedgerErrors.invalid("LEDGER_QUERY_INVALID");
            }
            validateScalar(value);
        });
        if (!groupBy.isEmpty() && definition.metrics().stream().anyMatch(m -> !groupBy.containsAll(m.unitDimensions()))) {
            throw LedgerErrors.invalid("LEDGER_UNIT_DIMENSION_REQUIRED");
        }
    }

    private static void validateScalar(ReportScalar value) {
        if (value instanceof ReportScalar.TextValue text && text.value().length() > 16384) throw LedgerErrors.invalid("LEDGER_VALUE_TOO_LARGE");
        if (value instanceof ReportScalar.NumberValue number && (number.value().precision() > 100 || Math.abs((long) number.value().scale()) > 100)) {
            throw LedgerErrors.invalid("LEDGER_VALUE_TOO_LARGE");
        }
        if (value instanceof ReportScalar.ErrorValue) throw LedgerErrors.invalid("LEDGER_SOURCE_INVALID");
    }

    private LedgerDefinition definition(SecurityContext context, String code, String version) {
        var value = definitions.get(key(context.appCode(), code, version));
        if (value == null) throw LedgerErrors.unavailable();
        return value;
    }
    private LedgerSource source(LedgerDefinition definition) {
        var source = sources.get(definition.sourceKey());
        if (source == null) throw LedgerErrors.unavailable();
        return source;
    }
    private static String textValue(ReportScalar value) {
        if (!(value instanceof ReportScalar.TextValue text)) throw LedgerErrors.invalid("LEDGER_SOURCE_INVALID");
        return text.value();
    }
    private static void require(SecurityContext context, String permission) {
        if (context == null || context.actor().actorType() != PrincipalType.SYS_USER
                || context.authMethod() != AuthenticationMethod.BEARER || context.sessionId() == null
                || !context.hasPermission(permission)) throw LedgerErrors.denied();
    }
    private static String key(String app, String code, String version) { return app + "/" + code + "/" + version; }
    private static <T> Map<String, T> registry(List<T> items, Function<T, String> key) {
        var result = new LinkedHashMap<String, T>();
        for (T item : items) if (result.putIfAbsent(key.apply(item), item) != null) throw LedgerErrors.invalid("LEDGER_DUPLICATE_REGISTRATION");
        return java.util.Collections.unmodifiableMap(result);
    }
    private String digest(Object value) { return Sha256Digests.bytes(json.write(value).getBytes(StandardCharsets.UTF_8)); }
    private record LoadedView(Snapshot snapshot, View view) { }
}
