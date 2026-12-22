package io.saasforge.workflow.core.runtime;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.SortedSet;
import java.util.TreeSet;

public final class WorkflowLoopReducerRegistry {

    private static final WorkflowLoopReducerRegistry EMPTY = new WorkflowLoopReducerRegistry(Map.of());

    private final Map<String, WorkflowLoopReducer> reducers;
    private final Map<String, WorkflowDeclaredLoopReducer> declaredReducers;

    private WorkflowLoopReducerRegistry(Map<String, WorkflowLoopReducer> reducers) {
        this.reducers = Map.copyOf(reducers);
        Map<String, WorkflowDeclaredLoopReducer> declarations = new LinkedHashMap<>();
        reducers.forEach((key, reducer) -> {
            WorkflowLoopReducerContract declaration;
            try {
                declaration = reducer.outputContract();
            } catch (RuntimeException exception) {
                throw invalidDeclaration();
            }
            if (declaration == null) {
                throw invalidDeclaration();
            }
            if (!key.equals(declaration.reducerKey())) {
                throw invalidDeclaration();
            }
            declarations.put(key, new WorkflowDeclaredLoopReducer(reducer, declaration));
        });
        this.declaredReducers = Map.copyOf(declarations);
    }

    public Optional<WorkflowLoopReducer> find(String reducerKey) {
        String requiredReducerKey = WorkflowRuntimeContracts.requireText(reducerKey, "reducerKey");
        return Optional.ofNullable(reducers.get(requiredReducerKey));
    }

    public Optional<WorkflowDeclaredLoopReducer> findDeclared(String reducerKey) {
        String requiredReducerKey = WorkflowRuntimeContracts.requireText(reducerKey, "reducerKey");
        return Optional.ofNullable(declaredReducers.get(requiredReducerKey));
    }

    public SortedSet<String> keys() {
        return java.util.Collections.unmodifiableSortedSet(new TreeSet<>(reducers.keySet()));
    }

    public static WorkflowLoopReducerRegistry empty() {
        return EMPTY;
    }

    public static WorkflowLoopReducerRegistry from(Map<String, WorkflowLoopReducer> reducers) {
        Map<String, WorkflowLoopReducer> copiedReducers = new LinkedHashMap<>();
        Objects.requireNonNull(reducers, "reducers must not be null")
                .forEach((key, reducer) -> copiedReducers.put(
                        WorkflowRuntimeContracts.requireText(key, "reducerKey"),
                        Objects.requireNonNull(reducer, "reducer must not be null")
                ));
        if (copiedReducers.isEmpty()) {
            return empty();
        }
        return new WorkflowLoopReducerRegistry(copiedReducers);
    }

    private static IllegalArgumentException invalidDeclaration() {
        return new IllegalArgumentException("Invalid workflow loop reducer registration");
    }
}
