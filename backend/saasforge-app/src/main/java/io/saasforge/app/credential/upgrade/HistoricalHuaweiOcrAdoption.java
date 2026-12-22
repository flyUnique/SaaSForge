package io.saasforge.app.credential.upgrade;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.app.credential.httpprovider.NativeOcrProviderRegistration;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseOcrNativeTargets;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowDefinitionIndex;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.quality.PostQualityConfiguration;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowDefinition;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFrozenFlowBinding;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowToolTargetBinding;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseOcrTargetEquivalence;
import io.saasforge.ocr.application.OcrCapabilityException;
import io.saasforge.ocr.port.OcrNativeCredentials.BindingIdentity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

final class HistoricalHuaweiOcrAdoption implements FileParseOcrTargetEquivalence {
    private static final String PROVIDER_CONFIGURATION = "ocr-provider-configuration";
    private static final String CUTOVER_ALIAS = """
            from ocr_huawei_historical_target_alias a
            join credential_adoption_batch cutover on cutover.id=a.adoption_attempt_id
                and cutover.batch_code='%s' and cutover.stage_version='%s'
                and cutover.state='CUTOVER' and cutover.cutover_execution_reference=a.cutover_execution_ref
            """.formatted(NativeOcrProviderRegistration.SIGNED_BATCH, NativeOcrProviderRegistration.SIGNED_STAGE);
    private static final String LIVE_ALIAS = CUTOVER_ALIAS + """
            join file_parse_profile_version p on p.id=a.profile_version_id and p.app_id=a.source_app_id
                and p.content_hash=a.profile_content_hash and p.status in ('PUBLISHED','RETIRED') and p.published_at is not null
            join ocr_native_provider_registration r on r.provider_id=a.target_provider_id and r.revision=a.target_provider_revision
                and r.binding_id=a.target_binding_id and r.owner_scope='GLOBAL' and r.cloud_vendor='HUAWEI' and r.state='ACTIVE'
            join credential_binding b on b.id=a.target_binding_id and b.binding_generation=a.target_binding_generation
                and b.consumer_type='OCR_NATIVE_PROVIDER' and b.consumer_id=r.provider_id and b.status='ACTIVE'
            """;

    private final JdbcTemplate jdbc;

    HistoricalHuaweiOcrAdoption(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    static void stage(JdbcTemplate jdbc, String originalProviderDigest, String managedProviderDigest,
            BindingIdentity binding, long adoptionAttempt, String cutoverReference) {
        var stageReader = JsonContractSupport.strictMapper().readerFor(new TypeReference<List<StageDefinition>>() { });
        jdbc.query("""
                select v.app_id,v.id,v.content_hash,v.stage_config::text
                from file_parse_profile_version v join file_parse_profile p on p.app_id=v.app_id and p.id=v.profile_id
                where v.status in ('PUBLISHED','RETIRED') and v.published_at is not null
                and v.published_display_name is not null and position('"ocr-provider-configuration"' in v.stage_config::text)>0
                """, row -> {
            Long app = row.getLong(1);
            Long version = row.getLong(2);
            String contentHash = row.getString(3);
            List<StageDefinition> stages = stageReader.readValue(row.getString(4));
            for (var node : nodes(stages)) {
                var pin = node.pin();
                if (app.equals(pin.consumerAppId()) && ("sha256:" + originalProviderDigest)
                        .equals(pin.implementation().configuration().get(PROVIDER_CONFIGURATION))) {
                    jdbc.update("""
                            insert into ocr_huawei_historical_target_alias(source_app_id,profile_version_id,profile_content_hash,
                                plan_digest,node_id,tool_code,tool_version,parameters_digest,ocr_profile_code,ocr_profile_version,
                                ocr_profile_digest,original_binding_digest,original_implementation_digest,target_provider_id,
                                target_provider_revision,target_binding_id,target_binding_generation,target_provider_configuration_digest,
                                adoption_attempt_id,cutover_execution_ref)
                            values (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                            on conflict (source_app_id,profile_version_id,plan_digest,node_id) do nothing
                            """, app, version, contentHash, node.planDigest(), node.definition().id(), pin.toolCode(), pin.toolVersion(),
                            pin.parametersDigest(), pin.targetCode(), pin.targetVersion(), pin.targetDefinitionDigest(),
                            pin.bindingDigest(), pin.implementation().digest(), binding.registrationId(), binding.revision(),
                            binding.bindingId(), binding.bindingGeneration(), managedProviderDigest, adoptionAttempt, cutoverReference);
                }
            }
        });
    }

    @Override
    public boolean permits(Check check) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 " + LIVE_ALIAS + """
                where a.qualified_at is not null and a.source_app_id=? and a.ocr_profile_code=? and a.ocr_profile_version=?
                  and a.ocr_profile_digest=? and a.tool_code=? and a.tool_version=? and a.parameters_digest=?
                  and a.original_binding_digest=? and a.original_implementation_digest=?
                  and a.replacement_binding_digest=? and a.replacement_implementation_digest=?)
                """, Boolean.class, check.sourceAppId(), check.profileCode(), check.profileVersion(), check.profileDigest(),
                check.toolCode(), check.toolVersion(), check.parametersDigest(), check.originalBindingDigest(),
                check.originalImplementationDigest(), check.replacementBindingDigest(), check.replacementImplementationDigest()));
    }

    record Qualification(long recorded, long available) {
        long unavailable() { return recorded - available; }
    }

    long recorded() {
        return jdbc.queryForObject("select count(*) " + CUTOVER_ALIAS, Long.class);
    }

    Qualification qualify(FileParseProfileRepository profiles, FileParseOcrNativeTargets targets, FileParseToolRegistry tools,
            TransactionTemplate transactions) {
        long recorded = recorded();
        var candidates = jdbc.query("""
                select a.source_app_id,a.profile_version_id,a.profile_content_hash,a.plan_digest,a.node_id,a.tool_code,
                    a.tool_version,a.parameters_digest,a.ocr_profile_code,a.ocr_profile_version,a.ocr_profile_digest,
                    a.original_binding_digest,a.original_implementation_digest,a.target_provider_configuration_digest,
                    a.replacement_binding_digest,a.replacement_implementation_digest
                """ + LIVE_ALIAS + """
                order by a.source_app_id,a.profile_version_id,a.plan_digest,a.node_id
                """, (row, index) -> new Candidate(row.getLong(1), row.getLong(2), row.getString(3), row.getString(4), row.getString(5),
                row.getString(6), row.getString(7), row.getString(8), row.getString(9), row.getString(10), row.getString(11),
                row.getString(12), row.getString(13), row.getString(14), row.getString(15), row.getString(16)));
        long available = 0;
        for (var proof : candidates) {
            if (Boolean.TRUE.equals(transactions.execute(status -> qualify(proof, profiles, targets, tools)))) available++;
        }
        return new Qualification(recorded, available);
    }

    private boolean qualify(Candidate proof, FileParseProfileRepository profiles, FileParseOcrNativeTargets targets,
            FileParseToolRegistry tools) {
        var published = profiles.findVersionById(proof.appId(), proof.versionId())
                .filter(version -> proof.contentHash().equals(version.contentHash()))
                .filter(version -> version.status() == FileParseProfileVersion.Status.PUBLISHED
                        || version.status() == FileParseProfileVersion.Status.RETIRED).orElse(null);
        if (published == null) return false;
        var node = nodes(published.stageConfig()).stream().filter(proof::matches).findFirst().orElse(null);
        if (node == null) return false;
        Check check;
        try {
            var tool = tools.require(proof.toolCode(), proof.toolVersion());
            check = targets.qualifyHistoricalReplacement(proof.appId(), node.definition().parameters(), tool,
                    node.pin(), proof.managedProviderDigest());
        } catch (IllegalArgumentException | OcrCapabilityException invalidCurrentConfiguration) {
            return false;
        }
        if (proof.replacementBinding() != null) {
            return proof.replacementBinding().equals(check.replacementBindingDigest())
                    && proof.replacementImplementation().equals(check.replacementImplementationDigest())
                    && permits(check);
        }
        jdbc.update("""
                update ocr_huawei_historical_target_alias a set replacement_binding_digest=?,
                    replacement_implementation_digest=?,qualified_at=clock_timestamp()
                where a.source_app_id=? and a.profile_version_id=? and a.plan_digest=? and a.node_id=? and a.qualified_at is null
                """, check.replacementBindingDigest(), check.replacementImplementationDigest(),
                proof.appId(), proof.versionId(), proof.planDigest(), proof.nodeId());
        return permits(check);
    }

    private static List<Node> nodes(List<StageDefinition> stages) {
        var result = new ArrayList<Node>();
        for (var stage : stages) {
            if (stage.skipped()) continue;
            if (FileParseFlowHosts.isHost(stage) && authenticPlan(stage.stageCode(), stage.safeParameters(), stage.frozenFlow())) {
                addNodes(result, stage.frozenFlow().plan());
            }
            for (var round : PostQualityConfiguration.rounds(stage)) {
                if (round.usesFlowHost() && authenticPlan(FileParseStageCode.EXTRACT, round.parameters(), round.frozenFlow())) {
                    addNodes(result, round.frozenFlow().plan());
                }
            }
        }
        return result;
    }

    private static boolean authenticPlan(FileParseStageCode stage, Map<String, Object> parameters, FileParseFrozenFlowBinding frozen) {
        return frozen != null && frozen.plan().stageCode() == stage && parameters.containsKey("flow")
                && FileParseFlowDefinition.parse(JsonContractSupport.strictMapper().valueToTree(parameters.get("flow")))
                        .digest().equals(frozen.definitionDigest());
    }

    private static void addNodes(List<Node> result, FileParseFlowPlan plan) {
        for (var node : FileParseFlowDefinitionIndex.of(plan.definition().body()).values()) {
            var pin = plan.targetBindings().get(node.id());
            if (node instanceof FileParseFlowNodeDefinition.Tool tool && pin != null
                    && pin.kind() == FileParseFlowToolTargetBinding.Kind.OCR && pin.toolCode().equals(tool.tool().code())
                    && pin.toolVersion().equals(tool.tool().version())) result.add(new Node(plan.digest(), tool, pin));
        }
    }

    private record Node(String planDigest, FileParseFlowNodeDefinition.Tool definition, FileParseFlowToolTargetBinding pin) { }

    private record Candidate(Long appId, Long versionId, String contentHash, String planDigest, String nodeId,
            String toolCode, String toolVersion, String parametersDigest, String profileCode, String profileVersion,
            String profileDigest, String originalBinding, String originalImplementation, String managedProviderDigest,
            String replacementBinding, String replacementImplementation) {
        boolean matches(Node node) {
            var pin = node.pin();
            return planDigest.equals(node.planDigest()) && nodeId.equals(node.definition().id()) && appId.equals(pin.consumerAppId())
                    && toolCode.equals(pin.toolCode()) && toolVersion.equals(pin.toolVersion()) && parametersDigest.equals(pin.parametersDigest())
                    && profileCode.equals(pin.targetCode()) && profileVersion.equals(pin.targetVersion())
                    && profileDigest.equals(pin.targetDefinitionDigest()) && originalBinding.equals(pin.bindingDigest())
                    && originalImplementation.equals(pin.implementation().digest());
        }
    }
}
