package io.saasforge.fileparsing.adapter.toolflow.debug;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.application.debug.FileParseDebugResumeChain;
import io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowNativeProofVerifier;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowProof;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowDecision;
import io.saasforge.fileparsing.port.FileParseDebugOutputFilePort;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseDebugFlowAuthorityPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowDecisionRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowDependencyRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowProofRepository;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import org.springframework.transaction.support.TransactionTemplate;

/** An actual new attempt consumes a retained File; the old attempt/native reference is never made its producer. */
public final class DebugFlowRetainedFileReuse {
    public static final String KIND="DEBUG_RETAINED_FILE";
    public record Evidence(String kind,FileParseDebugTechnicalFile file,Long sourceFlowRunId,Long sourceNodeId,Long sourceAttemptId,
            String sourceInputDigest,String sourceToolDigest,Long sourcePreparationId,String sourcePreparationDigest) { }
    private record Checked(Evidence evidence,List<FileParseFlowProof.Dependency> dependencies) { }
    private final FileParseDebugFlowAuthorityPort authority;
    private final FileParseDebugRepository repository;
    private final FileParseDebugOutputFilePort files;
    private final DebugFlowSourceAccess access;
    private final DebugFlowRetainedFileProof proof;
    private final FileParseFlowDecisionRepository decisions;
    private final FileParseFlowDependencyRepository dependencies;
    private final TransactionTemplate transactions;
    private final Clock clock;
    public DebugFlowRetainedFileReuse(FileParseDebugFlowAuthorityPort authority,FileParseDebugRepository repository,
            FileParseDebugOutputFilePort files,DebugFlowSourceAccess access,DebugFlowRetainedFileProof proof,
            FileParseFlowDecisionRepository decisions,FileParseFlowDependencyRepository dependencies,TransactionTemplate transactions,Clock clock) {
        this.authority=Objects.requireNonNull(authority);this.repository=Objects.requireNonNull(repository);this.files=Objects.requireNonNull(files);
        this.access=Objects.requireNonNull(access);this.proof=Objects.requireNonNull(proof);this.decisions=Objects.requireNonNull(decisions);
        this.dependencies=Objects.requireNonNull(dependencies);this.transactions=Objects.requireNonNull(transactions);this.clock=Objects.requireNonNull(clock);
    }
    public FileParseFlowRuntimeRecords.DecisionSnapshot bind(FileParseFlowNodeLease lease,DebugFlowSourceAccess.Preflight preflight,
            DebugFlowToolSources.Source source) {
        var current=authority.requireCurrent(lease);DebugFlowSourceAccess.requirePreflight(current,preflight);
        var file=Objects.requireNonNull(source.derived());
        require(source.original().artifactId().equals(file.sourceArtifactId()) && source.original().checksumSha256().equals(file.sourceDigest())
                && preflight.source().artifacts().stream().anyMatch(value -> value.artifactId().equals(source.original().artifactId())
                    && digest(value).equals(digest(source.original()))));
        checked(current.owner(),current.debugRun(),current.runCase(),file);
        var material=new DebugFlowSourceAccess.Material(current,preflight.revision(),preflight.source(),preflight.targets(),preflight.requester());
        return transactions.execute(status -> {
            access.lockOwners(material);
            return authority.transact(lease,owner -> {
                DebugFlowSourceAccess.requirePreflight(owner,preflight);
                access.verifyLocked(material,file.fileCode(),file);files.lockTechnical(preflight.requester(),file);
                var checked=checked(owner.owner(),owner.debugRun(),owner.runCase(),file);
                var evidence=JsonContractSupport.strictMapper().valueToTree(checked.evidence());
                var receipt=decisions.append(new FlowDecision(lease.node(),lease.authority().flowGeneration(),FileParseFlowRuntimeRecords.DecisionType.REUSE,
                        slot(lease.attemptId(),file.id()),lease.attemptId(),null,lease.authority().inputDigest(),lease.authority().toolDigest(),evidence,
                        checked.evidence().sourceAttemptId(),checked.evidence().sourcePreparationId(),null,lease.executionRef()));
                for(var dependency:checked.dependencies())dependencies.bind(new FileParseFlowRuntimeRecords.DependencySnapshot(MybatisPlusIdGenerator.nextId(),
                        owner.owner().scope(),owner.flowRun().id(),lease.attemptId(),dependency.kind(),dependency.referenceId(),dependency.role(),
                        dependency.digest(),clock.instant(),lease.executionRef()));
                authority.requireCurrent(lease);
                return receipt;
            });
        });
    }
    /** Historical proof use: no claim, File/network IO, quota confirmation or requirement for a live source lease. */
    public List<FileParseFlowProof.Dependency> verify(FileParseFlowProofRepository.Snapshot snapshot,FileParseFlowRuntimeRecords.DecisionSnapshot receipt) {
        require(snapshot.run().owner() instanceof FileParseFlowOwner.DebugOwner);
        var owner=(FileParseFlowOwner.DebugOwner)snapshot.run().owner();
        require(receipt.type()==FileParseFlowRuntimeRecords.DecisionType.REUSE && receipt.scope().equals(owner.scope())
                && receipt.flowRunId().equals(snapshot.run().id()) && receipt.evidenceDigest().equals(CanonicalJson.sha256Hex(receipt.evidence().json())));
        var evidence=JsonContractSupport.readContract(receipt.evidence().json(),Evidence.class);require(KIND.equals(evidence.kind()));
        var run=repository.findRun(new FileParseDebugRecords.Scope(owner.scope().tenantId(),owner.scope().sourceAppId()),owner.runId()).orElseThrow(DebugFlowRetainedFileReuse::invalid);
        var item=repository.pageRunCases(run.scope(),run.runId(),0,100).stream().filter(value -> value.runCaseId().equals(owner.runCaseId())).findFirst().orElseThrow(DebugFlowRetainedFileReuse::invalid);
        var attempt=snapshot.attempts().stream().filter(value -> value.id().equals(receipt.attemptId())).findFirst().orElseThrow(DebugFlowRetainedFileReuse::invalid);
        require(receipt.slot().equals(slot(attempt.id(),evidence.file().id())) && receipt.nodeId().equals(attempt.nodeId())
                && receipt.flowGeneration()==attempt.flowGeneration() && receipt.inputDigest().equals(attempt.inputDigest()) && receipt.ruleDigest().equals(attempt.toolDigest())
                && Objects.equals(receipt.originalAttemptId(),evidence.sourceAttemptId()) && Objects.equals(receipt.reuseSourceDecisionId(),evidence.sourcePreparationId())
                && run.frozenDigest().equals(snapshot.run().definition().debugSnapshotDigest()));
        var checked=checked(owner,run,item,evidence.file());require(digest(checked.evidence()).equals(receipt.evidenceDigest()));
        for(var dependency:checked.dependencies())require(snapshot.dependencies().stream().anyMatch(value -> value.attemptId().equals(attempt.id())
                && value.referenceKind().equals(dependency.kind()) && value.referenceId().equals(dependency.referenceId())
                && value.referenceRole().equals(dependency.role()) && value.contentDigest().equals(dependency.digest())));
        return checked.dependencies();
    }
    private Checked checked(FileParseFlowOwner.DebugOwner owner,FileParseDebugRecords.Run run,FileParseDebugRecords.RunCase item,FileParseDebugTechnicalFile file) {
        require(file.scope().equals(run.scope()) && !file.runId().equals(run.runId()) && file.side().name().equals(owner.side().name())
                && file.rootCode().equals(owner.rootCode()) && file.planDigest().equals(owner.sidePlanDigest()) && file.flowAttemptId()!=null);
        var chain=FileParseDebugResumeChain.read(repository,run.scope(),run.runId());
        require(chain.stream().skip(1).anyMatch(value -> value.runId().equals(file.runId())));
        var original=repository.pageRunCases(run.scope(),file.runId(),0,100).stream().filter(value -> value.runCaseId().equals(file.runCaseId())
                && value.caseOrder()==item.caseOrder() && value.revisionId().equals(item.revisionId())).findFirst().orElseThrow(DebugFlowRetainedFileReuse::invalid);
        var caseDependency=FileParseDebugResumeChain.caseDependency(file.sourceRequestId(),original);
        var pins=repository.pinnedDependencies(run.scope(),FileParseDebugRecords.OwnerType.RUN,run.runId());
        require(pins.contains(caseDependency) && pins.containsAll(file.dependencies()));
        FileParseFlowNativeProofVerifier.Observation nativeFile=proof.verify(file);
        var producer=nativeFile.producer();var preparation=nativeFile.preparation();
        var evidence=new Evidence(KIND,file,producer.flowRunId(),producer.nodeId(),producer.id(),producer.inputDigest(),producer.toolDigest(),
                preparation.decisionId(),digest(preparation));
        var closure=List.of(new FileParseFlowProof.Dependency("DEBUG_TECHNICAL_FILE",file.id(),"REUSE_SOURCE",digest(file)),
                new FileParseFlowProof.Dependency("DEBUG_RUN_CASE",original.runCaseId(),"REUSE_SOURCE",caseDependency.digest()),
                new FileParseFlowProof.Dependency("FLOW_RUN",producer.flowRunId(),"REUSE_SOURCE",file.callDigest()),
                new FileParseFlowProof.Dependency("FLOW_ATTEMPT",producer.id(),"REUSE_SOURCE",digest(producer)),
                new FileParseFlowProof.Dependency(preparation.reference().kind(),preparation.reference().id(),"REUSE_SOURCE",preparation.plan().digest()));
        return new Checked(evidence,closure);
    }
    private static String slot(Long attemptId,Long fileId){return "debug-file/"+attemptId+"/"+fileId;}
    private static String digest(Object value){return CanonicalJson.sha256Hex(JsonContractSupport.strictMapper().valueToTree(value));}
    private static void require(boolean valid){if(!valid)throw invalid();}
    private static IllegalStateException invalid(){return new IllegalStateException("DEBUG_RETAINED_FILE_REUSE_INVALID");}
}
