package io.saasforge.fileparsing.adapter.toolflow.debug;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseDebugStaging;
import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeUse;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor.PortGrant;
import io.saasforge.fileparsing.port.FileParseDebugOutputFilePort;
import io.saasforge.fileparsing.port.FileParseDebugOutputFilePort.Role;
import io.saasforge.fileparsing.port.FileParseDebugStagingRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseDebugFlowAuthorityPort;
import io.saasforge.fileparsing.port.toolflow.NativeCallOperation;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import java.util.Map;
import java.util.Objects;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Existing native File/staging ledger owns storage uncertainty. Graph acceptance remains a separate transaction. */
public final class DebugNativeFileCall implements NativeCallOperation {
    public static final String KIND="DEBUG_STAGING";
    public static final String TARGET="debug.file-output";
    public static String bindingDigest(io.saasforge.expression.model.ExpressionImplementationManifest implementation) {
        return Sha256Digests.framed("file-parse-debug-native-file/v1",implementation.digest());
    }
    private static final JsonMapper JSON=JsonContractSupport.strictMapper();
    private final FileParseFlowNodeLease lease;
    private final FileParseDebugFlowAuthorityPort authority;
    private final FileParseDebugStagingRepository staging;
    private final FileParseDebugOutputFilePort files;
    private final SecurityContext execution;
    private final Role role;
    private final byte[] bytes;
    private final int maximumBytes;
    private final Map<String,Object> metadata;
    private final String bindingDigest;
    private final io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowBudgetService budgets;
    public DebugNativeFileCall(FileParseFlowNodeLease lease,FileParseDebugFlowAuthorityPort authority,
            FileParseDebugStagingRepository staging,FileParseDebugOutputFilePort files,SecurityContext execution,
            Role role,byte[] bytes,int maximumBytes,Map<String,Object> metadata,String bindingDigest,
            io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowBudgetService budgets) {
        this.lease=Objects.requireNonNull(lease); this.authority=Objects.requireNonNull(authority);
        this.staging=Objects.requireNonNull(staging); this.files=Objects.requireNonNull(files); this.execution=Objects.requireNonNull(execution);
        this.role=Objects.requireNonNull(role); this.bytes=Objects.requireNonNull(bytes).clone();
        this.maximumBytes=maximumBytes; this.metadata=FileParseFlowContracts.values(metadata,65536);
        this.bindingDigest=FileParseFlowContracts.digest(bindingDigest); this.budgets=Objects.requireNonNull(budgets);
        require(role!=Role.OUTPUT && role!=Role.DIFF && maximumBytes>0 && maximumBytes<=FileParseDebugRecords.MAXIMUM_OUTPUT_BYTES
                && bytes.length<=maximumBytes && execution.actor().actorType()==PrincipalType.SYSTEM && execution.actor().actorId()==null
                && execution.executionReference().equals(lease.executionRef())
                && execution.tenantId().equals(lease.node().run().scope().tenantId()) && execution.appId().equals(lease.node().run().scope().sourceAppId()));
    }
    public NativeCallPlan plan(String purpose) {
        return new NativeCallPlan(KIND,TARGET,"1",bindingDigest,inputDigest(lease.authority().inputDigest(),role,Sha256Digests.bytes(bytes),JSON.valueToTree(metadata)),
                purpose,1,lease.authority().leaseUntil());
    }
    @Override public String nativeKind() { return KIND; }
    @Override public PortGrant requiredGrant() { return PortGrant.ARTIFACT_WRITE; }
    @Override public Preparation prepare(String identity,NativeCallPlan plan) {
        validate(plan); var current=authority.requireCurrent(lease);
        var reserved=files.reserveFlow(execution,current,role,bytes,maximumBytes,identity);
        var fact=staging.find(current.debugRun().scope(),reserved.fileCode(),true).orElseThrow();
        var snapshot=JSON.createObjectNode(); snapshot.put("callIdentity",identity); snapshot.set("nativePlan",JSON.valueToTree(plan));
        snapshot.put("flowRunId",lease.node().run().runId().toString()); snapshot.put("nodeId",lease.node().nodeId().toString());
        snapshot.put("producerAttemptId",lease.attemptId().toString()); snapshot.set("owner",JSON.valueToTree(current.owner()));
        snapshot.put("toolInputDigest",lease.authority().inputDigest()); snapshot.put("role",role.name()); snapshot.put("outputDigest",reserved.digest());
        snapshot.set("outputMetadata",JSON.valueToTree(metadata));
        var frozen=FileParseFlowContracts.json(snapshot,262144);
        budgets.reserve(current.owner(),new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.Budget(0,
                JsonContractSupport.canonicalJson(frozen).getBytes(java.nio.charset.StandardCharsets.UTF_8).length,0));
        staging.bindFlowOutput(fact.scope(),fact.id(),lease.attemptId(),frozen);
        return new Preparation(new NativeReference(KIND,fact.id(),NativeUse.DISPATCH,plan.slot(),plan.targetBindingDigest()),true);
    }
    @Override public void verify(NativeReference reference,String identity,NativeCallPlan plan) {
        var fact=required(reference,plan); require(fact.flowOutputSnapshot().path("callIdentity").asString().equals(identity));
    }
    @Override public NativeCallOutcome dispatch(NativeReference reference,NativeCallPlan plan) {
        var fact=required(reference,plan);
        if (fact.state()!=FileParseDebugStaging.State.RESERVED) return outcome(fact,reference);
        require(reference.use()==NativeUse.DISPATCH && fact.flowAttemptId().equals(lease.attemptId())
                && fact.execution().executionReference().equals(lease.executionRef()));
        authority.requireCurrent(lease);
        files.upload(new FileParseDebugOutputFilePort.Staged(fact.execution(),fact.runId(),fact.runCaseId(),role,
                fact.fileId(),fact.fileCode(),fact.digest(),fact.sizeBytes()),bytes);
        return lookup(reference,plan);
    }
    @Override public NativeCallOutcome lookup(NativeReference reference,NativeCallPlan plan) { return outcome(required(reference,plan),reference); }
    private FileParseDebugStaging required(NativeReference reference,NativeCallPlan plan) {
        validate(plan); var scope=lease.node().run().scope();
        var fact=staging.find(new FileParseDebugRecords.Scope(scope.tenantId(),scope.sourceAppId()),reference.id()).orElseThrow();
        var snapshot=fact.flowOutputSnapshot(); require(snapshot!=null);
        verifySnapshot(fact,reference,plan,snapshot.path("callIdentity").asString(),lease.node().run().runId(),lease.node().nodeId(),lease.authority().inputDigest());
        require(fact.role().name().equals(role.name()) && fact.digest().equals(Sha256Digests.bytes(bytes)) && fact.sizeBytes()==bytes.length
                && CanonicalJson.sha256Hex(snapshot.path("outputMetadata")).equals(CanonicalJson.sha256Hex(JSON.valueToTree(metadata))));
        return fact;
    }
    private void validate(NativeCallPlan plan) {
        require(plan.nativeKind().equals(KIND) && plan.targetCode().equals(TARGET) && plan.targetVersion().equals("1")
                && plan.targetBindingDigest().equals(bindingDigest) && !plan.deadline().isAfter(lease.authority().leaseUntil())
                && plan.inputDigest().equals(inputDigest(lease.authority().inputDigest(),role,Sha256Digests.bytes(bytes),JSON.valueToTree(metadata))));
    }
    public static void verifySnapshot(FileParseDebugStaging fact,NativeReference reference,NativeCallPlan plan,String identity,
            Long flowId,Long nodeId,String toolInputDigest) {
        var snapshot=fact.flowOutputSnapshot();
        require(snapshot!=null && fact.flowAttemptId()!=null && CanonicalJson.sha256Hex(snapshot).equals(fact.flowOutputDigest()),"SNAPSHOT");
        require(reference.kind().equals(KIND) && reference.id().equals(fact.id()) && reference.slot().equals(plan.slot())
                && reference.targetBindingDigest().equals(plan.targetBindingDigest()),"REFERENCE");
        require(snapshot.path("callIdentity").asString().equals(identity) && JsonContractSupport.readContract(snapshot.path("nativePlan"),NativeCallPlan.class).equals(plan),"PLAN");
        require(snapshot.path("flowRunId").asString().equals(flowId.toString()) && snapshot.path("nodeId").asString().equals(nodeId.toString())
                && snapshot.path("producerAttemptId").asString().equals(fact.flowAttemptId().toString()),"ORIGIN");
        require(snapshot.path("toolInputDigest").asString().equals(toolInputDigest) && snapshot.path("role").asString().equals(fact.role().name())
                && snapshot.path("outputDigest").asString().equals(fact.digest()),"OUTPUT");
        require(plan.inputDigest().equals(inputDigest(toolInputDigest,Role.valueOf(fact.role().name()),fact.digest(),snapshot.path("outputMetadata"))),"INPUT");
    }

    public static FileParseFlowOwner.DebugOwner snapshotOwner(FileParseDebugStaging fact) {
        require(fact.flowOutputSnapshot()!=null);
        return JsonContractSupport.readContract(fact.flowOutputSnapshot().path("owner"),FileParseFlowOwner.DebugOwner.class);
    }
    static NativeCallOutcome outcome(FileParseDebugStaging fact,NativeReference reference) {
        if (fact.state()==FileParseDebugStaging.State.UPLOADED || fact.state()==FileParseDebugStaging.State.PUBLISHED)
            return new NativeCallOutcome.KnownReturned(reference,JSON.valueToTree(Map.of("stagingId",fact.id().toString(),"fileId",fact.fileId().toString(),
                    "fileCode",fact.fileCode(),"checksumSha256",fact.digest(),"snapshotDigest",fact.flowOutputDigest())));
        return new NativeCallOutcome.Unknown(reference,"DEBUG_FILE_OUTCOME_UNCONFIRMED");
    }
    private static String inputDigest(String toolInputDigest,Role role,String outputDigest,JsonNode metadata) {
        return CanonicalJson.sha256Hex(JSON.valueToTree(Map.of("toolInputDigest",toolInputDigest,"role",role,"outputDigest",outputDigest,"metadata",metadata)));
    }
    private static void require(boolean valid) { require(valid,"BINDING"); }
    private static void require(boolean valid,String field) { if (!valid) throw new IllegalArgumentException("DEBUG_FLOW_NATIVE_FILE_"+field+"_DRIFT"); }
}
