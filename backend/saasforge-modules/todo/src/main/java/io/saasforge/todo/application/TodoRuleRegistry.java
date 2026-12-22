package io.saasforge.todo.application;

import java.util.List;
import java.util.Optional;
import java.util.Set;

public interface TodoRuleRegistry {

    Optional<TodoCreateRule> findCreateRule(Long appId, String eventType);

    Set<String> closeBizTypes(Long appId, String eventType);

    boolean hasAnyCreateRule(String eventType);

    boolean hasAnyCloseRule(String eventType);

    List<TodoCreateRule> createRules(Long appId);

    default boolean isCloseEvent(Long appId, String eventType) {
        return !closeBizTypes(appId, eventType).isEmpty();
    }
}
