package io.saasforge.fileparsing.core.toolflow.definition;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import io.saasforge.expression.model.ExpectedResultType;
import io.saasforge.fileparsing.core.quality.FileParseContentFailureReason;
import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;

import java.math.BigDecimal;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({@JsonSubTypes.Type(value = FileParseFlowNodeDefinition.Tool.class, name = "TOOL"),
        @JsonSubTypes.Type(value = FileParseFlowNodeDefinition.Sequence.class, name = "SEQUENCE"),
        @JsonSubTypes.Type(value = FileParseFlowNodeDefinition.Switch.class, name = "SWITCH"),
        @JsonSubTypes.Type(value = FileParseFlowNodeDefinition.Parallel.class, name = "PARALLEL"),
        @JsonSubTypes.Type(value = FileParseFlowNodeDefinition.Foreach.class, name = "FOREACH"),
        @JsonSubTypes.Type(value = FileParseFlowNodeDefinition.Fallback.class, name = "FALLBACK")})
public sealed interface FileParseFlowNodeDefinition permits FileParseFlowNodeDefinition.Tool, FileParseFlowNodeDefinition.Sequence,
        FileParseFlowNodeDefinition.Switch, FileParseFlowNodeDefinition.Parallel, FileParseFlowNodeDefinition.Foreach, FileParseFlowNodeDefinition.Fallback {
    String id();
    enum Kind { TOOL, SEQUENCE, SWITCH, PARALLEL, FOREACH, FALLBACK }
    enum Join { ALL }
    enum FailurePolicy { REQUIRE_ALL, COLLECT_OUTCOMES }
    @JsonIgnore default Kind kind() {
        return switch (this) {
            case Tool ignored -> Kind.TOOL;
            case Sequence ignored -> Kind.SEQUENCE;
            case Switch ignored -> Kind.SWITCH;
            case Parallel ignored -> Kind.PARALLEL;
            case Foreach ignored -> Kind.FOREACH;
            case Fallback ignored -> Kind.FALLBACK;
        };
    }
    @JsonIgnore default List<FileParseFlowNodeDefinition> children() {
        return switch (this) {
            case Tool ignored -> List.of();
            case Sequence v -> v.steps();
            case Switch v -> java.util.stream.Stream.concat(v.cases().stream().map(Case::body), java.util.stream.Stream.of(v.defaultBranch().body())).toList();
            case Parallel v -> v.branches().stream().map(Branch::body).toList();
            case Foreach v -> List.of(v.body());
            case Fallback v -> v.attempts().stream().map(Attempt::body).toList();
        };
    }
    record ToolRef(String code, String version) {
        public ToolRef { code = FileParseFlowContracts.code(code); version = FileParseFlowContracts.version(version); }
    }
    record Retry(int maxAttempts) {
        public Retry { if (maxAttempts < 1 || maxAttempts > 3) throw new IllegalArgumentException("tool retry budget must be 1 to 3"); }
    }
    record Tool(String id, ToolRef tool, Map<String, FileParseValueBinding> inputs,
            Map<String, Object> parameters, Retry retry) implements FileParseFlowNodeDefinition {
        public Tool {
            id = FileParseFlowContracts.id(id); Objects.requireNonNull(tool); Objects.requireNonNull(retry);
            inputs = Map.copyOf(Objects.requireNonNull(inputs));
            for (String key : inputs.keySet()) FileParseFlowContracts.portName(key);
            parameters = FileParseFlowContracts.values(parameters, 262144);
        }
    }
    record Sequence(String id, List<FileParseFlowNodeDefinition> steps,
            @JsonProperty("yield") FileParseValueBinding yieldValue) implements FileParseFlowNodeDefinition {
        public Sequence { id = FileParseFlowContracts.id(id); steps = List.copyOf(Objects.requireNonNull(steps)); Objects.requireNonNull(yieldValue); }
    }
    record Case(String code, FileParseEvalDefinition when, FileParseFlowNodeDefinition body) {
        public Case {
            code = FileParseFlowContracts.id(code); Objects.requireNonNull(when); Objects.requireNonNull(body);
            if (when.resultType() != ExpectedResultType.BOOLEAN) throw new IllegalArgumentException("flow condition must return BOOLEAN");
        }
    }
    record Branch(String code, FileParseFlowNodeDefinition body) {
        public Branch { code = FileParseFlowContracts.id(code); Objects.requireNonNull(body); }
    }
    record Switch(String id, List<Case> cases, @JsonProperty("default") Branch defaultBranch) implements FileParseFlowNodeDefinition {
        public Switch {
            id = FileParseFlowContracts.id(id); cases = List.copyOf(Objects.requireNonNull(cases)); Objects.requireNonNull(defaultBranch);
            var codes = new HashSet<String>();
            for (Case item : cases) if (!codes.add(item.code())) throw new IllegalArgumentException("duplicate switch case");
            if (!codes.add(defaultBranch.code())) throw new IllegalArgumentException("duplicate default case");
        }
    }
    record Parallel(String id, List<Branch> branches, Join join) implements FileParseFlowNodeDefinition {
        public Parallel {
            id = FileParseFlowContracts.id(id); branches = List.copyOf(Objects.requireNonNull(branches)); Objects.requireNonNull(join);
            if (branches.isEmpty() || branches.stream().map(Branch::code).distinct().count() != branches.size())
                throw new IllegalArgumentException("parallel requires distinct branches");
        }
    }
    record Foreach(String id, FileParseValueBinding items, int parallelism, FailurePolicy failurePolicy,
            FileParseFlowNodeDefinition body, @JsonInclude(JsonInclude.Include.NON_NULL)
            Integer maximumItems) implements FileParseFlowNodeDefinition {
        public Foreach {
            id = FileParseFlowContracts.id(id); Objects.requireNonNull(items); Objects.requireNonNull(failurePolicy); Objects.requireNonNull(body);
            if (parallelism < 1 || parallelism > 32) throw new IllegalArgumentException("flow concurrency must be 1 to 32");
            if(maximumItems!=null && (maximumItems<1 || maximumItems>10000))throw new IllegalArgumentException("flow item tightening bound must be 1 to 10000");
        }
    }
    record ContinueOn(boolean qualityRejected, Set<FileParseContentFailureReason> contentReasons) {
        public ContinueOn {
            contentReasons = FileParseFlowContracts.orderedEnums(contentReasons);
        }
    }
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Acceptance(List<String> requiredPaths, Integer minimumFieldCount, Integer minimumTextLength,
            BigDecimal minimumConfidence, FileParseEvalDefinition expression) {
        public Acceptance {
            requiredPaths = requiredPaths == null ? List.of() : List.copyOf(requiredPaths);
            requiredPaths.forEach(FileParseFlowContracts::pointer);
            if (minimumFieldCount != null && minimumFieldCount < 0 || minimumTextLength != null && minimumTextLength < 0
                    || minimumConfidence != null && (minimumConfidence.signum() < 0 || minimumConfidence.compareTo(BigDecimal.ONE) > 0)
                    || expression != null && expression.resultType() != ExpectedResultType.BOOLEAN)
                throw new IllegalArgumentException("invalid flow acceptance");
        }
    }
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Attempt(String code, FileParseFlowNodeDefinition body, Acceptance acceptance) {
        public Attempt { code = FileParseFlowContracts.id(code); Objects.requireNonNull(body); }
    }
    record Fallback(String id, List<Attempt> attempts, ContinueOn continueOn) implements FileParseFlowNodeDefinition {
        public Fallback {
            id = FileParseFlowContracts.id(id); attempts = List.copyOf(Objects.requireNonNull(attempts)); Objects.requireNonNull(continueOn);
            if (attempts.isEmpty() || attempts.size() > 4 || attempts.stream().map(Attempt::code).distinct().count() != attempts.size())
                throw new IllegalArgumentException("fallback requires one to four distinct attempts");
        }
    }
}
