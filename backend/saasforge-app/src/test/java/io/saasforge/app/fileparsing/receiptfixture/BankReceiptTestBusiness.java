package io.saasforge.app.fileparsing.receiptfixture;

import io.saasforge.fileparsing.adapter.capability.FileParseNativeContent;
import io.saasforge.fileparsing.application.flow.FileParseRoutingConfiguration;
import io.saasforge.fileparsing.core.business.BusinessAdoptionResult;
import io.saasforge.fileparsing.core.business.BusinessMatchResult;
import io.saasforge.fileparsing.core.business.BusinessValidationResult;
import io.saasforge.fileparsing.core.business.FileParseBusinessAction;
import io.saasforge.fileparsing.core.business.FileParseBusinessContext;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandler;
import io.saasforge.fileparsing.core.business.FileParseBusinessIssue;
import io.saasforge.fileparsing.core.business.FileParseBusinessReadCriteria;
import io.saasforge.fileparsing.core.business.FileParseBusinessReadScope;
import io.saasforge.fileparsing.core.business.FileParseBusinessReference;
import io.saasforge.fileparsing.core.business.FileParseCandidateView;
import io.saasforge.fileparsing.core.business.FileParseReviewedCandidate;
import io.saasforge.fileparsing.core.business.FileParseSourceBinding;
import io.saasforge.fileparsing.core.business.FileParseSubmissionAuthorization;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseGroupState;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.FileParseRoutingProvider;
import io.saasforge.fileparsing.port.FileParseStageProcessor;
import io.saasforge.fileparsing.port.ReadFileParseArtifactContentCommand;
import io.saasforge.messaging.core.ConnectionAccess;
import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.MessageChannel;
import io.saasforge.messaging.core.MessageEnvelope;
import io.saasforge.messaging.core.ResolvedSubscription;
import io.saasforge.messaging.port.BrokerClientFactory;
import io.saasforge.messaging.port.BrokerConsumerHandle;
import io.saasforge.messaging.port.BrokerProducerHandle;
import io.saasforge.messaging.port.MessageReceiver;
import io.saasforge.security.SecurityContext;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/** Test-only business module: catalog and adopted facts are owned here, through saasforge ports. */
final class BankReceiptTestBusiness implements FileParseRoutingProvider, FileParseBusinessHandler {
    static final String ENTRY_HANDLER = "fixture.bank-receipt-entry";
    static final String HANDLER = "fixture.bank-receipt";
    static final String PROBE_PROCESSOR = "fixture.receipt-probe";
    static final String BUSINESS_TYPE = "SYNTHETIC_RECEIPT";
    private static final JsonMapper JSON = new JsonMapper();

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final AtomicInteger adoptionCalls = new AtomicInteger();

    BankReceiptTestBusiness(JdbcTemplate jdbc, PlatformTransactionManager manager) {
        this.jdbc = jdbc;
        this.transactions = new TransactionTemplate(manager);
    }

    void initializeSchema() {
        // Immutable publication facts. Each App owns its own version namespace.
        jdbc.execute("""
                CREATE TABLE fixture_receipt_release (
                    app_id bigint NOT NULL, version_code varchar(128) NOT NULL,
                    content_digest char(64) NOT NULL, catalog jsonb NOT NULL,
                    published_by bigint NOT NULL, published_at timestamptz NOT NULL,
                    PRIMARY KEY (app_id, version_code)
                )
                """);
        // Replaceable publication pointer updated atomically with the immutable publication.
        jdbc.execute("""
                CREATE TABLE fixture_receipt_active_release (
                    app_id bigint PRIMARY KEY, version_code varchar(128) NOT NULL,
                    activated_by bigint NOT NULL, activated_at timestamptz NOT NULL
                )
                """);
        // Fixture-owned authorized cases and immutable adoption actions.
        jdbc.execute("""
                CREATE TABLE fixture_receipt_case (
                    app_id bigint NOT NULL, tenant_id bigint NOT NULL, case_code varchar(128) NOT NULL,
                    owner_user_id bigint NOT NULL, created_by bigint NOT NULL, created_at timestamptz NOT NULL,
                    PRIMARY KEY (app_id, tenant_id, case_code)
                )
                """);
        jdbc.execute("""
                CREATE TABLE fixture_receipt_entry_grant (
                    app_id bigint NOT NULL, tenant_id bigint NOT NULL, case_code varchar(128) NOT NULL,
                    entry_operator_id bigint NOT NULL, granted_by bigint NOT NULL, granted_at timestamptz NOT NULL,
                    PRIMARY KEY (app_id, tenant_id, case_code, entry_operator_id)
                )
                """);
        jdbc.execute("""
                CREATE TABLE fixture_receipt_adoption (
                    app_id bigint NOT NULL, tenant_id bigint NOT NULL, candidate_id bigint NOT NULL,
                    case_code varchar(128) NOT NULL, payload jsonb NOT NULL,
                    adopted_by bigint NOT NULL, adopted_at timestamptz NOT NULL,
                    PRIMARY KEY (app_id, tenant_id, candidate_id)
                )
                """);
    }

    ReleaseRef publish(SecurityContext operator, FileParseProfileVersion entry, FileParseRoutingConfiguration saasforge,
                       String version, String classicPrefix) {
        requireTenantInstallation(operator.appId(), operator.tenantId());
        var catalog = new Catalog(List.of(
                new Bank("river", List.of("River Bank", "River Mark")),
                new Bank("harbor", List.of("Harbor Bank", "Harbor Mark"))),
                List.of(new Format("river", "classic", route("river-classic", version,
                                "narrative", "PREFIX", "MEMO:", classicPrefix + " ")),
                        new Format("river", "digital", route("river-digital", version,
                                "remark", "EXACT", "PRINTED", "digital receipt")),
                        new Format("harbor", "classic", route("harbor-classic", version,
                                "description", "CONTAINS", "#OCR#", ""))));
        JsonNode snapshot = JSON.valueToTree(catalog);
        String digest = CanonicalJson.sha256Hex(snapshot);
        var reference = new ReleaseRef(operator.appId(), version, digest);
        saasforge.validateRelease(entry, manifest(reference, catalog));
        transactions.executeWithoutResult(transaction -> {
            jdbc.update("""
                    INSERT INTO fixture_receipt_release(app_id,version_code,content_digest,catalog,published_by,published_at)
                    VALUES (?,?,?,?::jsonb,?,now())
                    """, operator.appId(), version, digest, CanonicalJson.toCanonicalString(snapshot), operator.actor().actorId());
            jdbc.update("""
                    INSERT INTO fixture_receipt_active_release(app_id,version_code,activated_by,activated_at)
                    VALUES (?,?,?,now())
                    ON CONFLICT(app_id) DO UPDATE SET version_code=excluded.version_code,
                        activated_by=excluded.activated_by, activated_at=excluded.activated_at
                    """, operator.appId(), version, operator.actor().actorId());
        });
        return reference;
    }

    @Override
    public String code() {
        return "fixture.receipt-routing";
    }

    @Override
    public String version() {
        return "1";
    }

    @Override
    public ReleaseRef currentRelease(Long appId, Long tenantId) {
        requireTenantInstallation(appId, tenantId);
        return jdbc.query("""
                SELECT version_code, content_digest
                FROM fixture_receipt_active_release
                JOIN fixture_receipt_release USING (app_id,version_code)
                WHERE app_id=?
                """, (row, index) -> new ReleaseRef(appId, row.getString("version_code"), row.getString("content_digest")), appId)
                .stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Fixture has no active receipt catalog"));
    }

    @Override
    public Release readRelease(Long appId, Long tenantId, String version) {
        var stored = load(appId, tenantId, version);
        return manifest(stored.reference(), stored.catalog());
    }

    @Override
    public Match match(FileParseExecutionScope scope, ReleaseRef release, JsonNode evidence) {
        var stored = load(scope.sourceAppId(), scope.tenantId(), release.version());
        if (!stored.reference().equals(release)) {
            throw new IllegalArgumentException("Receipt release cannot drift");
        }
        var probe = evidence.path("probe");
        String mark = probe.path("issuerMark").asText();
        List<Bank> banks = stored.catalog().banks().stream().filter(bank -> bank.marks().contains(mark)).toList();
        if (banks.isEmpty()) {
            return unresolved(MatchStatus.UNKNOWN, stored.catalog().formats());
        }
        List<Format> bankFormats = stored.catalog().formats().stream()
                .filter(format -> banks.stream().anyMatch(bank -> bank.code().equals(format.bank())))
                .toList();
        if (banks.size() > 1) {
            return unresolved(MatchStatus.AMBIGUOUS, bankFormats);
        }
        String fingerprint = probe.path("formatMark").asText();
        List<Format> formats = bankFormats.stream().filter(format -> format.fingerprint().equals(fingerprint)).toList();
        return switch (formats.size()) {
            case 0 -> unresolved(MatchStatus.UNKNOWN, bankFormats);
            case 1 -> new Match(MatchStatus.MATCHED, formats.getFirst().route().code(), List.of());
            default -> unresolved(MatchStatus.AMBIGUOUS, formats);
        };
    }

    private StoredCatalog load(Long appId, Long tenantId, String version) {
        requireTenantInstallation(appId, tenantId);
        return jdbc.query("""
                SELECT content_digest, catalog::text FROM fixture_receipt_release WHERE app_id=? AND version_code=?
                """, (row, index) -> {
            JsonNode payload = JSON.readTree(row.getString(2));
            String digest = row.getString(1);
            if (!CanonicalJson.sha256Hex(payload).equals(digest)) {
                throw new IllegalStateException("Receipt fixture catalog content changed after publication");
            }
            return new StoredCatalog(new ReleaseRef(appId, version, digest), JSON.treeToValue(payload, Catalog.class));
        }, appId, version).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Unknown receipt catalog version"));
    }

    private void requireTenantInstallation(Long appId, Long tenantId) {
        if (!Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT exists(SELECT 1 FROM sys_tenant_app WHERE app_id=? AND tenant_id=? AND status='ACTIVE')
                """, Boolean.class, appId, tenantId))) {
            throw new IllegalArgumentException("Receipt fixture App is not active for this tenant");
        }
    }

    private static Route route(String code, String version, String field, String match, String text, String replacement) {
        JsonNode rules = JSON.valueToTree(List.of(Map.of(
                "id", code + "-memo", "path", "/fields/" + field, "match", match,
                "text", text, "replacement", replacement)));
        return new Route(code, targetProfile(code), 1, Granularity.GROUP,
                JSON.valueToTree(Map.of("version", version, "digest", CanonicalJson.sha256Hex(rules), "rules", rules)));
    }

    private static Release manifest(ReleaseRef reference, Catalog catalog) {
        return new Release(reference, catalog.formats().stream().map(Format::route).toList());
    }

    private static Match unresolved(MatchStatus status, List<Format> formats) {
        return new Match(status, null, formats.stream().map(format -> format.route().code()).toList());
    }

    static String targetProfile(String code) {
        return "fixture-receipt-" + code;
    }

    void openCase(SecurityContext operator, String caseCode) {
        requireTenantInstallation(operator.appId(), operator.tenantId());
        jdbc.update("""
                INSERT INTO fixture_receipt_case(app_id,tenant_id,case_code,owner_user_id,created_by,created_at)
                VALUES (?,?,?,?,?,now())
                """, operator.appId(), operator.tenantId(), caseCode, operator.actor().actorId(), operator.actor().actorId());
    }

    void grantEntryAccess(SecurityContext owner, String caseCode, Long operatorId) {
        int written = jdbc.update("""
                INSERT INTO fixture_receipt_entry_grant(app_id,tenant_id,case_code,entry_operator_id,granted_by,granted_at)
                SELECT app_id,tenant_id,case_code,?,owner_user_id,now()
                FROM fixture_receipt_case WHERE app_id=? AND tenant_id=? AND case_code=? AND owner_user_id=?
                """, operatorId, owner.appId(), owner.tenantId(), caseCode, owner.actor().actorId());
        if (written != 1) {
            throw new IllegalArgumentException("Receipt entry grant requires the case owner");
        }
    }

    private boolean hasDelegatedEntryAccess(FileParseBusinessContext context, FileParseBusinessReference reference) {
        return BUSINESS_TYPE.equals(reference.bizType()) && Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT exists(SELECT 1 FROM fixture_receipt_entry_grant
                    WHERE app_id=? AND tenant_id=? AND case_code=? AND entry_operator_id=?)
                """, Boolean.class, context.appId(), context.tenantId(), reference.bizId(), context.principalId()));
    }

    @Override
    public String handlerCode() {
        return HANDLER;
    }

    @Override
    public FileParseSubmissionAuthorization authorizeSubmission(FileParseBusinessContext context,
                                                                FileParseBusinessReference reference, String fileCode) {
        requireAccess(context, reference, FileParseBusinessAction.OPERATE);
        return new FileParseSubmissionAuthorization(fileCode, reference,
                new FileParseSourceBinding(BUSINESS_TYPE, reference.bizId(), "INPUT"));
    }

    @Override
    public FileParseBusinessReadScope resolveReadScope(FileParseBusinessContext context,
                                                       FileParseBusinessAction action, FileParseBusinessReadCriteria criteria) {
        return FileParseBusinessReadScope.only(Set.copyOf(jdbc.queryForList("""
                SELECT case_code FROM fixture_receipt_case WHERE app_id=? AND tenant_id=? AND owner_user_id=?
                """, String.class, context.appId(), context.tenantId(), context.principalId())));
    }

    @Override
    public void requireAccess(FileParseBusinessContext context, FileParseBusinessReference reference,
                              FileParseBusinessAction action) {
        if (!BUSINESS_TYPE.equals(reference.bizType()) || !Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT exists(SELECT 1 FROM fixture_receipt_case WHERE app_id=? AND tenant_id=? AND case_code=? AND owner_user_id=?)
                """, Boolean.class, context.appId(), context.tenantId(), reference.bizId(), context.principalId()))) {
            throw new IllegalArgumentException("Receipt business case is not accessible");
        }
    }

    @Override
    public BusinessMatchResult match(FileParseBusinessContext context, FileParseBusinessReference reference,
                                     FileParseCandidateView candidate) {
        requireAccess(context, reference, FileParseBusinessAction.OPERATE);
        return BusinessMatchResult.matched();
    }

    @Override
    public BusinessValidationResult validate(FileParseBusinessContext context, FileParseBusinessReference reference,
                                             FileParseCandidateView candidate) {
        requireAccess(context, reference, FileParseBusinessAction.OPERATE);
        JsonNode receipt = JSON.valueToTree(candidate.candidate()).at("/receipts/0");
        if (candidate.identity().sourceAppId().equals(context.appId())
                && candidate.identity().tenantId().equals(context.tenantId())
                && !candidate.identity().artifactReferences().isEmpty()
                && !receipt.path("memo").asText().isBlank()
                && receipt.path("amount").isNumber() && receipt.path("amount").decimalValue().signum() > 0) {
            return BusinessValidationResult.valid();
        }
        return BusinessValidationResult.invalid(List.of(new FileParseBusinessIssue("INVALID_FIXTURE_RECEIPT",
                "BLOCKING", "/receipts", "Receipt requires provenance, a memo and a positive amount")));
    }

    @Override
    public BusinessAdoptionResult adopt(FileParseBusinessContext context, FileParseBusinessReference reference,
                                        FileParseReviewedCandidate candidate) {
        requireAccess(context, reference, FileParseBusinessAction.REVIEW);
        adoptionCalls.incrementAndGet();
        Long candidateId = candidate.identity().candidateItemId();
        jdbc.update("""
                INSERT INTO fixture_receipt_adoption(app_id,tenant_id,candidate_id,case_code,payload,adopted_by,adopted_at)
                VALUES (?,?,?,?,?::jsonb,?,now())
                """, context.appId(), context.tenantId(), candidateId, reference.bizId(),
                JSON.writeValueAsString(candidate.candidate()), context.principalId());
        return new BusinessAdoptionResult(BUSINESS_TYPE, candidateId.toString(), "ADOPTED");
    }

    List<String> adoptedMemos(SecurityContext operator) {
        return jdbc.queryForList("""
                SELECT payload#>>'{receipts,0,memo}' FROM fixture_receipt_adoption WHERE app_id=? AND tenant_id=?
                """, String.class, operator.appId(), operator.tenantId());
    }

    int adoptionCount() {
        return adoptionCalls.get();
    }

    record Catalog(List<Bank> banks, List<Format> formats) { }
    record Bank(String code, List<String> marks) { }
    record Format(String bank, String fingerprint, Route route) { }
    record StoredCatalog(ReleaseRef reference, Catalog catalog) { }

    @TestConfiguration(proxyBeanMethods = false)
    static class Configuration {
        @Bean
        BankReceiptTestBusiness receiptFixtureBusiness(JdbcTemplate jdbc, PlatformTransactionManager manager) {
            return new BankReceiptTestBusiness(jdbc, manager);
        }

        @Bean
        FileParseBusinessHandler receiptFixtureEntryHandler(BankReceiptTestBusiness business) {
            return new EntryHandler(business);
        }

        @Bean
        BrokerClientFactory receiptFixtureBroker() {
            return new BrokerClientFactory() {
                @Override
                public MessageBrokerType brokerType() {
                    return MessageBrokerType.KAFKA;
                }

                @Override
                public BrokerProducerHandle openProducer(ConnectionAccess access) {
                    return new BrokerProducerHandle() {
                        @Override
                        public void send(MessageEnvelope envelope, MessageChannel channel) { }

                        @Override
                        public void close() { }
                    };
                }

                @Override
                public BrokerConsumerHandle openConsumer(ConnectionAccess access, ResolvedSubscription subscription,
                                                         MessageReceiver receiver) {
                    throw new UnsupportedOperationException("Receipt fixture exercises durable Outbox publication only");
                }
            };
        }

        @Bean
        FileParseStageProcessor receiptFixtureProbe(FileParseArtifactPort artifacts) {
            return new ReceiptProbe(artifacts);
        }
    }

    private record EntryHandler(BankReceiptTestBusiness business) implements FileParseBusinessHandler {
        @Override
        public String handlerCode() {
            return ENTRY_HANDLER;
        }

        @Override
        public FileParseSubmissionAuthorization authorizeSubmission(FileParseBusinessContext context,
                                                                    FileParseBusinessReference reference, String fileCode) {
            return business.authorizeSubmission(context, reference, fileCode);
        }

        @Override
        public FileParseBusinessReadScope resolveReadScope(FileParseBusinessContext context,
                                                           FileParseBusinessAction action, FileParseBusinessReadCriteria criteria) {
            return business.resolveReadScope(context, action, criteria);
        }

        @Override
        public void requireAccess(FileParseBusinessContext context, FileParseBusinessReference reference,
                                  FileParseBusinessAction action) {
            if ((action == FileParseBusinessAction.READ || action == FileParseBusinessAction.OPERATE)
                    && business.hasDelegatedEntryAccess(context, reference)) {
                return;
            }
            business.requireAccess(context, reference, action);
        }

        @Override
        public BusinessMatchResult match(FileParseBusinessContext context, FileParseBusinessReference reference,
                                         FileParseCandidateView candidate) {
            return business.match(context, reference, candidate);
        }

        @Override
        public BusinessValidationResult validate(FileParseBusinessContext context, FileParseBusinessReference reference,
                                                 FileParseCandidateView candidate) {
            return business.validate(context, reference, candidate);
        }

        @Override
        public BusinessAdoptionResult adopt(FileParseBusinessContext context, FileParseBusinessReference reference,
                                            FileParseReviewedCandidate candidate) {
            return business.adopt(context, reference, candidate);
        }
    }

    private record ReceiptProbe(FileParseArtifactPort artifacts) implements FileParseStageProcessor {
        @Override
        public FileParseProcessorDescriptor descriptor() {
            return FileParseProcessorDescriptor.builder(PROBE_PROCESSOR, "1", FileParseStageCode.PREPARSE)
                    .supportedTargets(Set.of(FileParseExecutionTarget.IN_PROCESS))
                    .inputRoles(Set.of(FileParseArtifactRole.NATIVE_TEXT))
                    .build();
        }

        @Override
        public long maximumInputBytes() {
            return 1_048_576;
        }

        @Override
        public long maximumOutputBytes() {
            return 1_048_576;
        }

        @Override
        public FileParseProcessorResult execute(FileParseProcessorContext context) {
            var workspace = context.requireWorkspace();
            Map<String, Object> probes = new LinkedHashMap<>();
            for (var group : workspace.groups()) {
                var items = workspace.groupItems().stream().filter(item -> item.groupId().equals(group.groupId())).toList();
                if (group.state() != FileParseGroupState.CONFIRMED || items.size() != 1) {
                    throw new IllegalArgumentException("Test receipt probe expects one native source per confirmed group");
                }
                var source = workspace.artifacts().stream()
                        .filter(artifact -> artifact.artifactId().equals(items.getFirst().artifactId())
                                && artifact.artifactRole() == FileParseArtifactRole.NATIVE_TEXT)
                        .findFirst().orElseThrow();
                var content = artifacts.readContent(new ReadFileParseArtifactContentCommand(context.tenantId(),
                        context.sourceAppId(), context.requestId(), source.fileCode(), source.artifactRole(),
                        "file-parse-native", Set.of("application/json")));
                var fields = FileParseNativeContent.candidate(content.contentType(), content.bytes()).path("fields");
                // Probe output carries observed labels, never a selected route or Profile.
                probes.put(group.groupId().toString(), Map.of("issuerMark", fields.path("issuer").asText(),
                        "formatMark", fields.path("edition").asText()));
            }
            var output = new LinkedHashMap<>(context.safeInputs());
            output.put("documentProbes", Map.copyOf(probes));
            return FileParseProcessorResult.success(output);
        }
    }
}
