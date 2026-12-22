package io.saasforge.fileparsing.application.toolflow.query;

import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeState;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowState;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import tools.jackson.databind.JsonNode;

/** HTTP-neutral safe projections. Payloads, effect evidence, tokens and signed transports are never list fields. */
public final class FileParseFlowViews {
    private FileParseFlowViews() {
    }

    public record FlowOwnerQuery(Kind kind, Long requestId, Long debugRunId, Long runCaseId, Long flowId) {
        public enum Kind { PRODUCTION, DEBUG }

        public FlowOwnerQuery {
            Objects.requireNonNull(kind);
            FileParseFlowContracts.positiveId(flowId);
            if (kind == Kind.PRODUCTION) {
                FileParseFlowContracts.positiveId(requestId);
                if (debugRunId != null || runCaseId != null) {
                    throw new IllegalArgumentException("production Flow cannot carry Golden coordinates");
                }
            } else {
                FileParseFlowContracts.positiveId(debugRunId);
                FileParseFlowContracts.positiveId(runCaseId);
                if (requestId != null) {
                    throw new IllegalArgumentException("Golden Flow cannot carry a production request override");
                }
            }
        }

        public static FlowOwnerQuery production(Long requestId, Long flowId) {
            return new FlowOwnerQuery(Kind.PRODUCTION, requestId, null, null, flowId);
        }

        public static FlowOwnerQuery debug(Long runId, Long runCaseId, Long flowId) {
            return new FlowOwnerQuery(Kind.DEBUG, null, runId, runCaseId, flowId);
        }
    }

    public record FlowPageQuery(int pageNo, int pageSize) {
        public FlowPageQuery {
            if (pageNo < 1 || pageSize < 1 || pageSize > 100) {
                throw new IllegalArgumentException("Flow page requires pageNo >= 1 and pageSize between 1 and 100");
            }
        }

        public static FlowPageQuery of(Integer pageNo, Integer pageSize) {
            return new FlowPageQuery(pageNo == null ? 1 : pageNo, pageSize == null ? 20 : pageSize);
        }

        public long offset() {
            return (long) (pageNo - 1) * pageSize;
        }
    }

    public record FlowPage<T>(List<T> items, long total, int pageNo, int pageSize) {
        public FlowPage {
            items = List.copyOf(items);
            new FlowPageQuery(pageNo, pageSize);
            if (total < 0 || items.size() > pageSize) {
                throw new IllegalArgumentException("invalid bounded Flow page");
            }
        }
    }

    public record FlowNodeFilter(Long parentNodeId, boolean rootsOnly, FileParseFlowNodeState state, String nodePath, Integer itemOrder) {
        public FlowNodeFilter {
            if (parentNodeId != null) {
                FileParseFlowContracts.positiveId(parentNodeId);
            }
            if (itemOrder != null && (parentNodeId == null || itemOrder < 0 || itemOrder > 9999)
                    || rootsOnly && parentNodeId != null || nodePath != null && (nodePath.isBlank() || nodePath.length() > 4096)) {
                throw new IllegalArgumentException("invalid Flow node filter");
            }
        }

        public static FlowNodeFilter all() {
            return new FlowNodeFilter(null, false, null, null, null);
        }
    }

    public record FlowSummary(Long flowId, FileParseFlowOwner owner, Long stageReceiptId, FileParseFlowState state,
            long generation, long ownerGeneration, int executionWindowNo, Instant deadline, String planDigest,
            String resultDigest, String errorCode, String waitReason, Instant createdAt, Instant updatedAt) {
    }

    public record FlowStructure(String planDigest, List<FlowStructureNode> nodes) {
        public FlowStructure {
            planDigest = FileParseFlowContracts.digest(planDigest);
            nodes = List.copyOf(nodes);
            if (nodes.isEmpty() || nodes.size() > 256) throw new IllegalArgumentException("invalid static Flow structure budget");
        }
    }
    public record FlowStructureNode(String logicalId, String nodePath, String parentPath,
            FileParseFlowNodeDefinition.Kind kind, String toolCode, String toolVersion) { }

    public record FlowNodeView(Long nodeId, Long parentNodeId, String nodePath, Integer itemOrder,
            FileParseFlowNodeDefinition.Kind kind, FileParseFlowNodeState state, int currentAttempt,
            Long currentJobId, Long acceptedAttemptId, Long reuseDecisionId, String resultDigest,
            String errorType, String errorCode, Instant nextRunAt, Instant createdAt, Instant updatedAt) {
    }

    public record FlowAttemptView(Long attemptId, Long nodeId, int attemptNo,
            FileParseFlowRuntimeRecords.AttemptOutcome outcome, Long jobId, int jobAttempt,
            long ownerGeneration, long flowGeneration, int executionWindowNo, Long stageReceiptId,
            FileParseFlowRuntimeRecords.NativeReference nativeReference, String inputDigest, String toolDigest,
            String outputDigest, String errorType, String errorCode, Long reusedFromAttemptId,
            Instant deadline, Instant startedAt, Instant completedAt) {
    }

    public record FlowDecisionView(Long decisionId, Long nodeId, Long attemptId, long flowGeneration,
            FileParseFlowRuntimeRecords.DecisionType type, String selectedCode, String inputDigest,
            String ruleDigest, String evidenceDigest, Long originalAttemptId, Long reuseSourceDecisionId,
            Instant occurredAt) {
    }

    public record FlowItemView(Long itemId, Long foreachNodeId, int stableOrder,
            FileParseFlowRuntimeRecords.SourceKind sourceKind, Long sourceId, String sourceDigest,
            String collectionDigest, Instant frozenAt) {
    }

    public record FlowDependencyView(Long dependencyId, Long attemptId, String referenceKind, Long referenceId,
            String referenceRole, String contentDigest, Instant boundAt) {
    }

    /** Produced only after current business/source access is checked separately from list access. */
    public record AuthorizedFlowBody(String contentType, JsonNode value, String digest) {
        public AuthorizedFlowBody {
            if (!"application/json".equals(contentType)) {
                throw new IllegalArgumentException("Flow output is a bounded JSON body");
            }
            value = FileParseFlowContracts.json(value, 262144);
            if (!CanonicalJson.sha256Hex(value).equals(digest)) {
                throw new IllegalArgumentException("Flow body digest mismatch");
            }
        }

        public static AuthorizedFlowBody json(JsonNode value) {
            return new AuthorizedFlowBody("application/json", value, CanonicalJson.sha256Hex(value));
        }

        @Override
        public JsonNode value() {
            return value.deepCopy();
        }

        @Override
        public String toString() {
            return "AuthorizedFlowBody[contentType=" + contentType + ", digest=" + digest + "]";
        }
    }
}
