package io.saasforge.todo.application;

import java.util.Collection;
import java.util.List;

public interface TodoRuleProvider {

    /**
     * Platform capabilities apply to the app that executes them.
     * App-scoped providers return false and declare {@link #appId()}.
     */
    default boolean platformWide() {
        return false;
    }

    Long appId();

    Collection<TodoCreateRule> createRules();

    default Collection<TodoCloseRule> closeRules() {
        return List.of();
    }
}
