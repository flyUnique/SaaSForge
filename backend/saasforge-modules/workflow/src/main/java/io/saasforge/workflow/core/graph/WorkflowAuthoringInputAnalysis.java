package io.saasforge.workflow.core.graph;

import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * Snapshot-only authoring input metadata for designer assistance.
 *
 * <p>This object never grants release or runtime execution authority; publish still goes through the
 * strict graph and expression compilers.</p>
 */
public final class WorkflowAuthoringInputAnalysis {
    public sealed interface Input permits Available, Unavailable {
    }

    public record Available(WorkflowDataContractSnapshot snapshot) implements Input {
        public Available {
            Objects.requireNonNull(snapshot, "snapshot must not be null");
        }
    }

    public record Unavailable(UnavailableReason reason) implements Input {
        public Unavailable {
            Objects.requireNonNull(reason, "reason must not be null");
        }
    }

    public enum UnavailableReason {
        INVALID_STRUCTURE,
        DISCONNECTED_INPUT,
        AMBIGUOUS_INPUT,
        UNPROVED_LOOP,
        UNRESOLVED_DEPENDENCY
    }

    private final WorkflowDataContractOwner owner;
    private final String authoringDigest;
    private final Map<String, Input> inputs;

    WorkflowAuthoringInputAnalysis(
            WorkflowDataContractOwner owner,
            String authoringDigest,
            Map<String, Input> inputs
    ) {
        WorkflowDataContractSources.require(owner);
        WorkflowDataContractSources.requireDigest(authoringDigest);
        WorkflowDataContractSources.require(inputs);
        this.owner = owner;
        this.authoringDigest = authoringDigest;
        Map<String, Input> copied = new TreeMap<>();
        inputs.forEach((nodeKey, input) -> {
            WorkflowDataContractSources.requireKey(nodeKey);
            WorkflowDataContractSources.require(input);
            if (input instanceof Available available) {
                WorkflowDataContractSnapshot snapshot = available.snapshot();
                if (!authoringDigest.equals(snapshot.versionInput().authoringDigest())
                        || !WorkflowDataContractSlots.input(nodeKey).equals(snapshot.contractKey())) {
                    throw WorkflowDataContractSources.invalid();
                }
            }
            if (copied.put(nodeKey, input) != null) {
                throw WorkflowDataContractSources.invalid();
            }
        });
        this.inputs = Collections.unmodifiableMap(copied);
    }

    public WorkflowDataContractOwner owner() {
        return owner;
    }

    public String authoringDigest() {
        return authoringDigest;
    }

    public Map<String, Input> inputs() {
        return inputs;
    }
}
