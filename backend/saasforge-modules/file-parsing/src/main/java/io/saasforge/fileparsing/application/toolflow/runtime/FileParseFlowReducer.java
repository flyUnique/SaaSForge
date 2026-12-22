package io.saasforge.fileparsing.application.toolflow.runtime;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.application.toolflow.runtime.control.FallbackControl;
import io.saasforge.fileparsing.application.toolflow.runtime.control.ForeachControl;
import io.saasforge.fileparsing.application.toolflow.runtime.control.ParallelControl;
import io.saasforge.fileparsing.application.toolflow.runtime.control.SequenceControl;
import io.saasforge.fileparsing.application.toolflow.runtime.control.SwitchControl;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseEvalDefinition;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeState;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowDelta;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Deterministic proposals over accepted facts. It performs no Tool invocation, expression execution, or IO. */
public final class FileParseFlowReducer {
    /** Historical verification uses accepted facts only; it never proposes new work or consults wall time. */
    public FlowDelta verifyAccepted(FileParseFlowRuntimeRecords.FlowRunSnapshot run, FileParseFlowPlan plan,
            FileParseFlowRuntimeRecords.FlowRuntimeSnapshot facts) {
        if (!run.planDigest().equals(plan.digest()) || run.owner().toolStage() != plan.stageCode()
                || !run.inputDigest().equals(digest(run.inputPayload().json())) || !facts.unknownNodes().isEmpty())
            throw new IllegalArgumentException("FLOW_PROOF_PLAN_INPUT_INVALID");
        plan.inputSchema().validateValue(run.inputPayload().json());
        var state = new State(run, plan, facts, true);
        var result = state.delta(state.visit(plan.definition().body(), "body", null,
                new FileParseFlowBindings.Environment(run.inputPayload().json(), Map.of(), new LinkedHashMap<>())));
        if (result.status() != FlowDelta.Status.COMPLETE || !result.activations().isEmpty() || !result.decisions().isEmpty()
                || !result.evaluations().isEmpty() || !result.manifests().isEmpty())
            throw new IllegalArgumentException("FLOW_PROOF_CONTROL_INCOMPLETE");
        for (var fact : facts.nodes().values()) {
            if (!fact.node().scope().equals(run.owner().scope()) || !fact.node().flowRunId().equals(run.id())
                    || !fact.node().state().terminal() || fact.quality() != null && fact.quality().hardBlocked()
                    || !state.visitingKinds.containsKey(fact.node().instanceKey()) && fact.node().currentAttempt() > 0)
                throw new IllegalArgumentException("FLOW_PROOF_UNREACHABLE_EXECUTION");
        }
        return result;
    }
    public FlowDelta advance(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseFlowPlan plan,FileParseFlowRuntimeRecords.FlowRuntimeSnapshot facts) {
        var state=new State(run,plan,facts);
        try {
            if(!run.planDigest().equals(plan.digest()) || run.owner().toolStage()!=plan.stageCode()
                    || !run.inputDigest().equals(digest(run.inputPayload().json())))throw new IllegalArgumentException("FLOW_PLAN_INPUT_DRIFT");
            for(var fact:facts.nodes().values())if(!fact.node().scope().equals(run.owner().scope()) || !fact.node().flowRunId().equals(run.id()))throw new IllegalArgumentException("FLOW_FACT_SCOPE_INVALID");
            if(!facts.unknownNodes().isEmpty() || facts.nodes().values().stream().anyMatch(n -> n.node().state()==FileParseFlowNodeState.BLOCKED_UNKNOWN))return state.delta(Visit.unknown(null));
            var root=facts.nodes().get(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeIdentity.key(plan.digest(),"body",Map.of()));
            if(run.state()==io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowState.BLOCKED_UNKNOWN)return state.delta(Visit.unknown(null));
            if(run.state()==io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowState.FAILED) {
                if(root!=null && root.node().state()==FileParseFlowNodeState.FAILED)return state.delta(Visit.failed(root.node().instanceKey(),root.failure(),root.failureSummary()));
                var failure=hard(run.safeErrorCode()==null?"FLOW_FAILED":run.safeErrorCode());return state.delta(Visit.failed(null,failure,FileParseFlowRuntimeRecords.FailureSummary.of(failure,false)));
            }
            if(run.state()==io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowState.CANCELLED)throw new IllegalArgumentException("FLOW_CANCELLED");
            if(run.state()==io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowState.SUCCEEDED && (root==null || root.node().state()!=FileParseFlowNodeState.SUCCEEDED))throw new IllegalArgumentException("FLOW_ACCEPTED_ROOT_MISSING");
            if(facts.nodes().values().stream().anyMatch(n -> n.quality()!=null && n.quality().hardBlocked())) {
                state.cancelUnstarted(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeIdentity.key(plan.digest(),"body",Map.of()));
                if(new ParallelControl().hasStartedUnfinished(facts.nodes().values()))return state.delta(Visit.waiting(null));
                throw new IllegalArgumentException("FLOW_HARD_QUALITY_BLOCK");
            }
            if(!run.deadline().isAfter(facts.now()))throw new IllegalArgumentException("FLOW_DEADLINE_EXCEEDED");
            plan.inputSchema().validateValue(run.inputPayload().json());
            return state.delta(state.visit(plan.definition().body(),"body",null,new FileParseFlowBindings.Environment(run.inputPayload().json(),Map.of(),new LinkedHashMap<>())));
        } catch(IllegalArgumentException invalid) {
            String code=invalid.getMessage();if(code==null || !code.matches("FLOW_[A-Z0-9_]{1,120}"))code="FLOW_RUNTIME_CONTRACT_INVALID";
            return state.delta(Visit.failed(null,hard(code),FileParseFlowRuntimeRecords.FailureSummary.of(hard(code),false)));
        }
    }
    static String digest(Object value) { return CanonicalJson.sha256Hex(value instanceof JsonNode node?node:JsonContractSupport.strictMapper().valueToTree(value)); }
    static FileParseToolResult.Failure hard(String code) { return new FileParseToolResult.Failure(FileParseToolResult.FailureKind.HARD,code,Set.of(),List.of()); }
    private enum Result { SUCCESS,WAITING,FAILED,UNKNOWN }
    private record Visit(String key,Result result,FileParseFlowRuntimeRecords.Payload value,FileParseToolResult.Failure failure,FileParseFlowRuntimeRecords.FailureSummary summary) {
        static Visit waiting(String key) { return new Visit(key,Result.WAITING,null,null,null); }
        static Visit unknown(String key) { return new Visit(key,Result.UNKNOWN,null,null,null); }
        static Visit failed(String key,FileParseToolResult.Failure failure,FileParseFlowRuntimeRecords.FailureSummary summary) { return new Visit(key,Result.FAILED,null,failure,summary); }
    }
    private static final class State {
        final FileParseFlowRuntimeRecords.FlowRunSnapshot run;
        final FileParseFlowPlan plan;
        final FileParseFlowRuntimeRecords.FlowRuntimeSnapshot facts;
        final FileParseFlowBindings bindings=new FileParseFlowBindings();
        final List<FlowDelta.Activation> activations=new ArrayList<>();
        final List<FlowDelta.Decision> decisions=new ArrayList<>();
        final List<FlowDelta.Completion> completions=new ArrayList<>();
        final List<FlowDelta.Evaluation> evaluations=new ArrayList<>();
        final List<FlowDelta.ManifestRequest> manifests=new ArrayList<>();
        final Map<String,FileParseFlowNodeDefinition.Kind> visitingKinds=new LinkedHashMap<>();
        final Map<String,FileParseFlowRuntimeRecords.QualityEvidence> observedQuality=new LinkedHashMap<>();
        final boolean verifying;
        State(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseFlowPlan plan,FileParseFlowRuntimeRecords.FlowRuntimeSnapshot facts) { this(run,plan,facts,false); }
        State(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseFlowPlan plan,FileParseFlowRuntimeRecords.FlowRuntimeSnapshot facts,boolean verifying) { this.run=run;this.plan=plan;this.facts=facts;this.verifying=verifying; }
        String key(String path,FileParseFlowBindings.Environment env) { return io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeIdentity.key(plan.digest(),path,env.itemKeys()); }
        FileParseFlowRuntimeRecords.NodeFact fact(String path,FileParseFlowBindings.Environment env) { return facts.nodes().get(key(path,env)); }
        FlowDelta delta(Visit result) {
            if(result.result()==Result.FAILED || result.result()==Result.UNKNOWN)discardNewWork(0,0,0);
            var status=switch(result.result()) {case SUCCESS -> FlowDelta.Status.COMPLETE;case FAILED -> FlowDelta.Status.FAILED;case UNKNOWN -> FlowDelta.Status.BLOCKED_UNKNOWN;case WAITING -> FlowDelta.Status.WAITING;};
            boolean quality=result.summary()!=null && result.summary().qualityRejected() && result.failure()==null;
            return new FlowDelta(activations,decisions,completions,evaluations,manifests,status,result.value(),result.failure(),quality,result.summary(),status==FlowDelta.Status.WAITING?"NODES":null);
        }
        Visit visit(FileParseFlowNodeDefinition node,String path,String parent,FileParseFlowBindings.Environment env) {
            String key=key(path,env);visitingKinds.put(key,node.kind());var saved=facts.nodes().get(key);
            if(saved!=null) {
                if(!saved.node().nodePath().equals(path) || saved.node().kind()!=node.kind())throw new IllegalArgumentException("FLOW_NODE_IDENTITY_DRIFT");
                if(saved.node().state()==FileParseFlowNodeState.SUCCEEDED && (!verifying || node.kind()==FileParseFlowNodeDefinition.Kind.TOOL)) {
                    plan.nodeSchemas().get(node.id()).validateValue(saved.output().json());
                    return new Visit(key,Result.SUCCESS,saved.output(),null,null);
                }
                if(saved.node().state()==FileParseFlowNodeState.BLOCKED_UNKNOWN)return Visit.unknown(key);
                if(saved.node().state()==FileParseFlowNodeState.FAILED && (!verifying || node.kind()==FileParseFlowNodeDefinition.Kind.TOOL))return Visit.failed(key,saved.failure(),saved.failureSummary());
                if(saved.node().state()==FileParseFlowNodeState.CANCELLED || saved.node().state()==FileParseFlowNodeState.NOT_SELECTED)return Visit.failed(key,hard("FLOW_NODE_CANCELLED"),FileParseFlowRuntimeRecords.FailureSummary.of(hard("FLOW_NODE_CANCELLED"),false));
            }
            if(activations.size()>=64)return Visit.waiting(key);
            if(node instanceof FileParseFlowNodeDefinition.Tool tool) {
                boolean ready=true;
                for(var input:tool.inputs().entrySet())if(bindings.resolve(input.getValue(),path+"/inputs/"+input.getKey(),key,env,this::evaluate)==null)ready=false;
                if(saved==null || ready && saved.node().state()==FileParseFlowNodeState.PENDING)activate(node,path,parent,env,ready);
                return Visit.waiting(key);
            }
            if(saved==null)activate(node,path,parent,env,false);
            Visit result=switch(node) {
                case FileParseFlowNodeDefinition.Sequence sequence -> sequence(sequence,path,key,env);
                case FileParseFlowNodeDefinition.Switch choice -> choice(choice,path,key,env);
                case FileParseFlowNodeDefinition.Parallel parallel -> parallel(parallel,path,key,env);
                case FileParseFlowNodeDefinition.Foreach foreach -> foreach(foreach,path,key,env);
                case FileParseFlowNodeDefinition.Fallback fallback -> fallback(fallback,path,key,env);
                case FileParseFlowNodeDefinition.Tool ignored -> throw new IllegalStateException("Tool handled above");
            };
            if (verifying && (saved == null || result.result() == Result.SUCCESS
                    && (saved.node().state() != FileParseFlowNodeState.SUCCEEDED || !saved.output().json().equals(result.value().json()))
                    || result.result() == Result.FAILED && (saved.node().state() != FileParseFlowNodeState.FAILED
                        || !Objects.equals(saved.failure(), result.failure()) || !Objects.equals(saved.failureSummary(), result.summary()))))
                throw new IllegalArgumentException("FLOW_PROOF_CONTROL_OUTPUT_DRIFT");
            if(result.result()==Result.SUCCESS) {
                plan.nodeSchemas().get(node.id()).validateValue(result.value().json());
                var observed=observedQuality.get(key);
                if(observed==null && !key.equals(result.key())) {
                    observed=observedQuality.get(result.key());
                    if(observed==null) {var source=facts.nodes().get(result.key());observed=source==null?null:source.quality();}
                }
                if(observed!=null)observedQuality.put(key,observed);
                if (verifying && !Objects.equals(saved.quality(), observed)) throw new IllegalArgumentException("FLOW_PROOF_QUALITY_PROPAGATION_DRIFT");
                var evidence=new LinkedHashMap<String,Object>();evidence.put("value",result.value().json());evidence.put("resultDigest",digest(result.value().json()));if(observed!=null)evidence.put("quality",observed);
                decision(key,FileParseFlowRuntimeRecords.DecisionType.JOIN,"result",null,env.digest(),path,evidence);
                completions.add(new FlowDelta.Completion(key,FileParseFlowNodeState.SUCCEEDED,result.value(),null,false,null,observed));
            } else if(result.result()==Result.FAILED) {
                boolean quality=result.failure()==null && result.summary().qualityRejected();
                var evidence=new LinkedHashMap<String,Object>();evidence.put("failure",result.failure());evidence.put("qualityRejected",quality);evidence.put("failureSummary",result.summary());
                decision(key,FileParseFlowRuntimeRecords.DecisionType.JOIN,"failure",null,env.digest(),path,evidence);
                completions.add(new FlowDelta.Completion(key,FileParseFlowNodeState.FAILED,null,result.failure(),quality,result.summary(),null));
            }
            return new Visit(key,result.result(),result.value(),result.failure(),result.summary());
        }
        void activate(FileParseFlowNodeDefinition node,String path,String parent,FileParseFlowBindings.Environment env,boolean executable) {
            var item=env.loops().isEmpty()?null:env.loops().lastEntry().getValue();
            activations.add(new FlowDelta.Activation(key(path,env),path,node.id(),parent,item==null?null:item.key(),item==null?null:item.order(),node.kind(),executable));
        }
        Visit sequence(FileParseFlowNodeDefinition.Sequence sequence,String path,String key,FileParseFlowBindings.Environment env) {
            var children=sequence.steps().stream().map(child -> fact(path+"/steps/"+child.id(),env)).toList();
            int frontier=new SequenceControl().frontier(children);var completed=env;
            for(int i=0;i<frontier;i++) {
                if (verifying) visit(sequence.steps().get(i), path+"/steps/"+sequence.steps().get(i).id(), key, completed);
                completed=completed.with(sequence.steps().get(i).id(),children.get(i));
            }
            if(frontier<sequence.steps().size()) {
                var child=sequence.steps().get(frontier);var result=visit(child,path+"/steps/"+child.id(),key,completed);
                if(result.result()!=Result.SUCCESS)return result;
                return Visit.waiting(key); // Read back the newly committed child before exposing it to its successor.
            }
            var value=bindings.resolve(sequence.yieldValue(),path+"/yield",key,completed,this::evaluate);
            if(value!=null && sequence.yieldValue() instanceof io.saasforge.fileparsing.core.toolflow.definition.FileParseValueBinding.Reference ref
                    && ref.from()==io.saasforge.fileparsing.core.toolflow.definition.FileParseValueBinding.From.NODE_OUTPUT && ref.pointer().isEmpty()) {
                var source=completed.visible().get(ref.node());if(source!=null && source.quality()!=null)observedQuality.put(key,source.quality());
            }
            return value==null?Visit.waiting(key):success(key,value);
        }
        Visit choice(FileParseFlowNodeDefinition.Switch choice,String path,String key,FileParseFlowBindings.Environment env) {
            var values=new LinkedHashMap<String,Boolean>();boolean pending=false;
            for(var branch:choice.cases()) {
                var value=bindings.resolve(branch.when(),path+"/cases/"+branch.code()+"/when",key,env,this::evaluate);
                if(value==null)pending=true;else {if(!value.isBoolean())throw new IllegalArgumentException("FLOW_CONDITION_TYPE_INVALID");values.put(branch.code(),value.booleanValue());}
            }
            if(pending)return Visit.waiting(key);
            String selected=new SwitchControl().select(values,choice.defaultBranch().code());
            decision(key,FileParseFlowRuntimeRecords.DecisionType.SWITCH,"selection",selected,env.digest(),path,Map.of("matches",values,"selected",selected));
            for(var branch:choice.cases())if(branch.code().equals(selected))return visit(branch.body(),path+"/cases/"+branch.code()+"/body",key,env);
            return visit(choice.defaultBranch().body(),path+"/default/"+selected,key,env);
        }
        Visit parallel(FileParseFlowNodeDefinition.Parallel parallel,String path,String key,FileParseFlowBindings.Environment env) {
            int activationStart=activations.size(),evaluationStart=evaluations.size(),manifestStart=manifests.size();
            var results=new LinkedHashMap<String,Visit>();Visit failure=null;
            for(var branch:parallel.branches()) {
                var saved=fact(path+"/branches/"+branch.code(),env);
                if(saved!=null && saved.node().state()==FileParseFlowNodeState.FAILED)failure=Visit.failed(key,saved.failure(),saved.failureSummary());
            }
            for(var branch:parallel.branches()) {
                if(failure!=null && fact(path+"/branches/"+branch.code(),env)==null)continue;
                var result=visit(branch.body(),path+"/branches/"+branch.code(),key,env);results.put(branch.code(),result);
                if(result.result()==Result.UNKNOWN)return Visit.unknown(key);
                if(result.result()==Result.FAILED)failure=merge(failure,result,key);
            }
            if(failure!=null) {
                discardNewWork(activationStart,evaluationStart,manifestStart);cancelUnstarted(key);
                if(new ParallelControl().hasStartedUnfinished(descendants(key)))return Visit.waiting(key);
                return failure;
            }
            if(results.size()!=parallel.branches().size() || results.values().stream().anyMatch(result -> result.result()!=Result.SUCCESS))return Visit.waiting(key);
            var values=new LinkedHashMap<String,JsonNode>();results.forEach((code,result) -> values.put(code,result.value().json()));return success(key,JsonContractSupport.strictMapper().valueToTree(values));
        }
        Visit foreach(FileParseFlowNodeDefinition.Foreach foreach,String path,String key,FileParseFlowBindings.Environment env) {
            var source=bindings.resolve(foreach.items(),path+"/items",key,env,this::evaluate);if(source==null)return Visit.waiting(key);
            int maximum=foreach.maximumItems()==null?plan.limits().maximumItems():Math.min(foreach.maximumItems(),plan.limits().maximumItems());
            if(!source.isArray() || source.size()>maximum)throw new IllegalArgumentException("FLOW_ITEMS_LIMIT_EXCEEDED");
            var frozen=facts.manifests().get(key);
            if(frozen==null) {manifests.add(new FlowDelta.ManifestRequest(key,source));return Visit.waiting(key);}
            var items=new ForeachControl().verify(frozen,source,maximum);
            if(items.isEmpty() && !facts.emptyCollectionAllowed())throw new IllegalArgumentException("FLOW_EMPTY_COLLECTION");
            if(foreach.failurePolicy()==FileParseFlowNodeDefinition.FailurePolicy.COLLECT_OUTCOMES && !facts.collectOutcomesAllowed())throw new IllegalArgumentException("FLOW_COLLECT_OUTCOMES_FORBIDDEN");
            int activationStart=activations.size(),evaluationStart=evaluations.size(),manifestStart=manifests.size();
            int active=0;for(var item:items) {var saved=fact(path+"/body",env.item(foreach.id(),item));if(saved!=null && !saved.node().state().terminal())active++;}
            var outputs=new ArrayList<Map<String,Object>>();Visit failed=null;boolean pending=false;
            for(var item:items) {
                var nested=env.item(foreach.id(),item);var saved=fact(path+"/body",nested);
                if(saved==null && (active>=foreach.parallelism() || failed!=null)) {pending=true;continue;}
                if(saved==null)active++;
                var result=visit(foreach.body(),path+"/body",key,nested);
                if(result.result()==Result.UNKNOWN)return Visit.unknown(key);
                if(result.result()==Result.WAITING) {pending=true;continue;}
                var row=new LinkedHashMap<String,Object>();row.put("itemKey",item.itemKey());row.put("order",item.stableOrder());
                if(result.result()==Result.FAILED) {
                    boolean knownContent=result.summary()!=null && !result.summary().qualityRejected() && result.summary().kinds().equals(Set.of(FileParseToolResult.FailureKind.CONTENT));
                    if(foreach.failurePolicy()!=FileParseFlowNodeDefinition.FailurePolicy.COLLECT_OUTCOMES || !knownContent)failed=merge(failed,result,key);
                    else {
                        var body = Objects.requireNonNull(saved);
                        // A control node owns its complete failed subtree; it never owns a Tool attempt.
                        String reference = body.node().kind() == FileParseFlowNodeDefinition.Kind.TOOL
                                ? "attempt/" + Objects.requireNonNull(body.terminalAttemptId())
                                : "node/" + body.node().id();
                        row.put("outcome","KNOWN_FAILED");row.put("errorRef",reference);outputs.add(row);
                    }
                } else {row.put("outcome","SUCCEEDED");row.put("value",result.value().json());outputs.add(row);}
            }
            if(failed!=null) {discardNewWork(activationStart,evaluationStart,manifestStart);cancelUnstarted(key);if(new ParallelControl().hasStartedUnfinished(descendants(key)))return Visit.waiting(key);return failed;}
            if(pending)return Visit.waiting(key);
            String collection=items.isEmpty()?digest(List.of()):items.getFirst().collectionDigest();
            return success(key,JsonContractSupport.strictMapper().valueToTree(Map.of("collectionDigest",collection,"items",outputs)));
        }
        Visit fallback(FileParseFlowNodeDefinition.Fallback fallback,String path,String key,FileParseFlowBindings.Environment env) {
            Visit aggregate=null;var control=new FallbackControl();
            for(var attempt:fallback.attempts()) {
                String childPath=path+"/attempts/"+attempt.code();var result=visit(attempt.body(),childPath,key,env);
                if(result.result()==Result.WAITING || result.result()==Result.UNKNOWN)return result;
                var child=facts.nodes().get(result.key());if(child==null || result.result()==Result.SUCCESS && child.node().state()!=FileParseFlowNodeState.SUCCEEDED)return Visit.waiting(key);
                if(result.result()==Result.SUCCESS) {
                    boolean accepted=control.qualityAllows(attempt.acceptance(),result.value().json(),child.quality());
                    if(accepted && attempt.acceptance()!=null && attempt.acceptance().expression()!=null) {
                        var value=bindings.resolve(attempt.acceptance().expression(),childPath+"/acceptance",key,env.with(attempt.body().id(),child),this::evaluate);
                        if(value==null)return Visit.waiting(key);if(!value.isBoolean())throw new IllegalArgumentException("FLOW_CONDITION_TYPE_INVALID");accepted=value.booleanValue();
                    }
                    if(accepted) {
                        decision(key,FileParseFlowRuntimeRecords.DecisionType.FALLBACK_ACCEPTANCE,attempt.code(),attempt.code(),env.digest(),path,
                                Map.of("selected",attempt.code(),"resultDigest",child.node().resultDigest(),"nodeId",child.node().id()));
                        return result;
                    }
                    var summary=FileParseFlowRuntimeRecords.FailureSummary.of(null,true);
                    decision(key,FileParseFlowRuntimeRecords.DecisionType.QUALITY_REJECTED,attempt.code(),null,env.digest(),path,
                            Map.of("resultDigest",child.node().resultDigest(),"nodeId",child.node().id(),"qualityRejected",true));
                    result=Visit.failed(result.key(),null,summary);
                }
                aggregate=merge(aggregate,result,key);
                if(!control.mayContinue(fallback.continueOn(),result.summary()))return aggregate;
                var evidence=new LinkedHashMap<String,Object>();evidence.put("attempt",attempt.code());evidence.put("nodeId",child.node().id());
                evidence.put("terminalAttemptId",child.terminalAttemptId());evidence.put("resultDigest",child.node().resultDigest());evidence.put("failure",result.failure());evidence.put("failureSummary",result.summary());
                boolean existed=decision(key,FileParseFlowRuntimeRecords.DecisionType.FALLBACK_PREFIX,attempt.code(),null,env.digest(),path,evidence);
                if(!existed)return Visit.waiting(key); // Qualification must be committed and reread before the next attempt.
            }
            return Objects.requireNonNull(aggregate);
        }
        Visit merge(Visit prior,Visit next,String key) {
            if(prior==null)return new Visit(key,next.result(),next.value(),next.failure(),next.summary());
            var selected=priority(next.failure())>priority(prior.failure())?next.failure():prior.failure();
            return Visit.failed(key,selected,prior.summary().plus(next.summary()));
        }
        int priority(FileParseToolResult.Failure failure) {
            if(failure==null)return 0;
            return switch(failure.kind()) {case CONTENT -> 1;case TEMPORARY -> 2;case HARD -> 3;case UNKNOWN -> 4;};
        }
        void discardNewWork(int activationStart,int evaluationStart,int manifestStart) {
            var discarded=new java.util.HashSet<String>();
            for(var a:activations.subList(activationStart,activations.size()))if(!facts.nodes().containsKey(a.instanceKey()))discarded.add(a.instanceKey());
            activations.subList(activationStart,activations.size()).clear();evaluations.subList(evaluationStart,evaluations.size()).clear();manifests.subList(manifestStart,manifests.size()).clear();
            decisions.removeIf(d -> discarded.contains(d.nodeInstanceKey()));completions.removeIf(c -> discarded.contains(c.nodeInstanceKey()));
        }
        void cancelUnstarted(String root) {
            var descendants=descendants(root);var byId=new java.util.HashMap<Long,FileParseFlowRuntimeRecords.NodeFact>();facts.nodes().values().forEach(n -> byId.put(n.node().id(),n));
            var protectedIds=new java.util.HashSet<Long>();
            for(var node:descendants)if(node.node().state()==FileParseFlowNodeState.RUNNING || node.node().state()==FileParseFlowNodeState.WAITING_CALLBACK) {
                var current=node;while(current!=null && protectedIds.add(current.node().id()))current=byId.get(current.node().parentNodeId());
            }
            var completed=new java.util.HashSet<String>();completions.forEach(c -> completed.add(c.nodeInstanceKey()));
            for(var node:descendants)if(!node.node().state().terminal() && !protectedIds.contains(node.node().id()) && completed.add(node.node().instanceKey()))
                completions.add(new FlowDelta.Completion(node.node().instanceKey(),FileParseFlowNodeState.CANCELLED,null,null,false,null,null));
        }
        List<FileParseFlowRuntimeRecords.NodeFact> descendants(String key) {
            var root=facts.nodes().get(key);if(root==null)return List.of();var selected=new java.util.HashSet<Long>();selected.add(root.node().id());
            var result=new ArrayList<FileParseFlowRuntimeRecords.NodeFact>();boolean changed;
            do {changed=false;for(var node:facts.nodes().values())if(node.node().parentNodeId()!=null && selected.contains(node.node().parentNodeId()) && selected.add(node.node().id())) {result.add(node);changed=true;}}while(changed);
            return result;
        }
        Visit success(String key,JsonNode value) { return new Visit(key,Result.SUCCESS,new FileParseFlowRuntimeRecords.Payload(value,plan.limits().maximumNodeOutputBytes()),null,null); }
        boolean decision(String key,FileParseFlowRuntimeRecords.DecisionType type,String slot,String selected,String input,String path,Object evidence) {
            String rule=digest(Map.of("plan",plan.digest(),"path",path,"kind",type));var value=JsonContractSupport.canonicalTree(JsonContractSupport.strictMapper().valueToTree(evidence));
            var saved=facts.decisions().get(key+"/"+type+"/"+slot);
            if(saved!=null) {
                if(!saved.inputDigest().equals(input) || !saved.ruleDigest().equals(rule) || !Objects.equals(saved.selectedCode(),selected) || !saved.evidence().json().equals(value))throw new IllegalArgumentException("FLOW_DECISION_EVIDENCE_DRIFT");
                return true;
            }
            decisions.add(new FlowDelta.Decision(key,type,slot,selected,input,rule,value));return false;
        }
        JsonNode evaluate(FileParseEvalDefinition definition,String slot,String nodeKey,Map<String,Object> inputs) {
            var expression=plan.expressions().get(slot);if(expression==null)throw new IllegalArgumentException("FLOW_EXPRESSION_PLAN_MISSING");
            String input=digest(inputs);var node=facts.nodes().get(nodeKey);
            var kind=node==null?visitingKinds.get(nodeKey):node.node().kind();
            int attempt=0;
            if(kind==FileParseFlowNodeDefinition.Kind.TOOL) {
                boolean executing=node!=null && (node.node().state()==FileParseFlowNodeState.RUNNING || node.node().state()==FileParseFlowNodeState.WAITING_CALLBACK);
                attempt=node==null?1:executing?node.node().currentAttempt():node.node().currentAttempt()+1;
            }
            String key=io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowEvaluationIdentity.key(nodeKey,slot,input,run.generation(),attempt);
            var result=facts.evaluations().get(key);
            if(result==null) {if(evaluations.size()<16)evaluations.add(new FlowDelta.Evaluation(key,nodeKey,slot,input,expression,inputs));return null;}
            return io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowExpressionEvidence.require(expression,result,input);
        }
    }
}
