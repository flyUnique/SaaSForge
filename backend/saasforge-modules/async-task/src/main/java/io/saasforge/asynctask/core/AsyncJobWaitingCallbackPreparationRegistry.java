package io.saasforge.asynctask.core;

import io.saasforge.asynctask.port.AsyncJobWaitingCallbackPreparationHook;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class AsyncJobWaitingCallbackPreparationRegistry {

    private final Map<String, AsyncJobWaitingCallbackPreparationHook> hooks;

    public AsyncJobWaitingCallbackPreparationRegistry(List<AsyncJobWaitingCallbackPreparationHook> hooks) {
        Map<String, AsyncJobWaitingCallbackPreparationHook> indexed = new LinkedHashMap<>();
        for (AsyncJobWaitingCallbackPreparationHook hook : List.copyOf(Objects.requireNonNull(
                hooks,
                "hooks must not be null"
        ))) {
            AsyncJobWaitingCallbackPreparationHook requiredHook = Objects.requireNonNull(
                    hook,
                    "preparation hook must not be null"
            );
            String jobType = requireJobType(requiredHook.jobType());
            if (indexed.putIfAbsent(jobType, requiredHook) != null) {
                throw new IllegalArgumentException("duplicate async job waiting callback preparation hook for " + jobType);
            }
        }
        this.hooks = Map.copyOf(indexed);
    }

    public AsyncJobWaitingCallbackPreparationHook resolve(String jobType) {
        String requiredJobType = requireJobType(jobType);
        return find(requiredJobType).orElseThrow(() -> new IllegalArgumentException(
                "no async job waiting callback preparation hook is registered for " + requiredJobType
        ));
    }

    public Optional<AsyncJobWaitingCallbackPreparationHook> find(String jobType) {
        return Optional.ofNullable(hooks.get(requireJobType(jobType)));
    }

    private static String requireJobType(String jobType) {
        if (jobType == null || jobType.isBlank()) {
            throw new IllegalArgumentException("preparation hook jobType must not be blank");
        }
        return jobType;
    }
}
