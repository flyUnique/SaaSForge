package io.saasforge.workflow.port.approval;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public record WorkflowApprovalCandidateSet(List<String> candidateKeys) {

    public WorkflowApprovalCandidateSet {
        LinkedHashSet<String> normalized = new LinkedHashSet<>();
        Objects.requireNonNull(candidateKeys, "candidateKeys must not be null")
                .forEach(candidate -> normalized.add(requireText(candidate, "candidateKey")));
        candidateKeys = List.copyOf(normalized);
    }

    public boolean allowsAny(List<String> actorKeys) {
        Objects.requireNonNull(actorKeys, "actorKeys must not be null");
        Set<String> allowedCandidates = new LinkedHashSet<>(candidateKeys);
        return actorKeys.stream()
                .map(actorKey -> requireText(actorKey, "actorKey"))
                .anyMatch(allowedCandidates::contains);
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value.trim();
    }
}
