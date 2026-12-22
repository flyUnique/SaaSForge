package io.saasforge.todo.application;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public final class RegisteredTodoRuleRegistry implements TodoRuleRegistry {

    private final Map<CreateEventKey, TodoCreateRule> createRulesByEvent;
    private final Map<String, TodoCreateRule> platformCreateRulesByEvent;
    private final List<TodoCreateRule> platformCreateRules;
    private final Map<Long, List<TodoCreateRule>> createRulesByApp;
    private final Map<CloseEventKey, Set<String>> closeBizTypesByEvent;
    private final Map<String, Set<String>> platformCloseBizTypesByEvent;

    public RegisteredTodoRuleRegistry(Collection<? extends TodoRuleProvider> providers) {
        Objects.requireNonNull(providers, "providers must not be null");

        Map<CreateEventKey, TodoCreateRule> indexedByEvent = new LinkedHashMap<>();
        Map<CreateRuleCodeKey, TodoCreateRule> indexedByRuleCode = new LinkedHashMap<>();
        Map<String, TodoCreateRule> indexedPlatformByEvent = new LinkedHashMap<>();
        Map<String, TodoCreateRule> indexedPlatformByRuleCode = new LinkedHashMap<>();
        List<TodoCreateRule> platformRules = new ArrayList<>();
        Map<Long, List<TodoCreateRule>> indexedByApp = new LinkedHashMap<>();
        Map<CloseEventKey, LinkedHashSet<String>> closeIndex = new LinkedHashMap<>();
        Map<String, LinkedHashSet<String>> platformCloseIndex = new LinkedHashMap<>();

        for (TodoRuleProvider provider : providers) {
            TodoRuleProvider requiredProvider = Objects.requireNonNull(provider, "provider must not be null");
            if (requiredProvider.platformWide()) {
                registerPlatformCreateRules(
                        requiredProvider.createRules(), indexedPlatformByRuleCode, indexedPlatformByEvent, platformRules);
                registerPlatformCloseRules(requiredProvider.closeRules(), platformCloseIndex);
                continue;
            }
            Long appId = Objects.requireNonNull(requiredProvider.appId(), "provider appId must not be null");
            registerCreateRules(appId, requiredProvider.createRules(), indexedByRuleCode, indexedByEvent, indexedByApp);
            registerCloseRules(appId, requiredProvider.closeRules(), closeIndex);
        }

        Map<Long, List<TodoCreateRule>> immutableCreateRulesByApp = new LinkedHashMap<>();
        indexedByApp.forEach((appId, rules) -> immutableCreateRulesByApp.put(appId, List.copyOf(rules)));

        Map<CloseEventKey, Set<String>> immutableCloseRules = new LinkedHashMap<>();
        closeIndex.forEach((key, bizTypes) -> immutableCloseRules.put(
                key,
                Collections.unmodifiableSet(new LinkedHashSet<>(bizTypes))
        ));

        Map<String, Set<String>> immutablePlatformCloseRules = new LinkedHashMap<>();
        platformCloseIndex.forEach((eventType, bizTypes) -> immutablePlatformCloseRules.put(
                eventType,
                Collections.unmodifiableSet(new LinkedHashSet<>(bizTypes))
        ));

        this.createRulesByEvent = Map.copyOf(indexedByEvent);
        this.platformCreateRulesByEvent = Map.copyOf(indexedPlatformByEvent);
        this.platformCreateRules = List.copyOf(platformRules);
        this.createRulesByApp = Map.copyOf(immutableCreateRulesByApp);
        this.closeBizTypesByEvent = Map.copyOf(immutableCloseRules);
        this.platformCloseBizTypesByEvent = Map.copyOf(immutablePlatformCloseRules);
    }

    @Override
    public Optional<TodoCreateRule> findCreateRule(Long appId, String eventType) {
        String requiredEventType = Objects.requireNonNull(eventType, "eventType must not be null");
        TodoCreateRule appRule = createRulesByEvent.get(new CreateEventKey(
                Objects.requireNonNull(appId, "appId must not be null"),
                requiredEventType
        ));
        if (appRule != null) {
            return Optional.of(appRule);
        }
        return Optional.ofNullable(platformCreateRulesByEvent.get(requiredEventType));
    }

    @Override
    public Set<String> closeBizTypes(Long appId, String eventType) {
        String requiredEventType = Objects.requireNonNull(eventType, "eventType must not be null");
        LinkedHashSet<String> bizTypes = new LinkedHashSet<>(closeBizTypesByEvent.getOrDefault(new CloseEventKey(
                Objects.requireNonNull(appId, "appId must not be null"),
                requiredEventType
        ), Set.of()));
        bizTypes.addAll(platformCloseBizTypesByEvent.getOrDefault(requiredEventType, Set.of()));
        return Set.copyOf(bizTypes);
    }

    @Override
    public boolean hasAnyCreateRule(String eventType) {
        String requiredEventType = Objects.requireNonNull(eventType, "eventType must not be null");
        return platformCreateRulesByEvent.containsKey(requiredEventType)
                || createRulesByEvent.keySet().stream()
                .anyMatch(key -> key.eventType().equals(requiredEventType));
    }

    @Override
    public boolean hasAnyCloseRule(String eventType) {
        String requiredEventType = Objects.requireNonNull(eventType, "eventType must not be null");
        return platformCloseBizTypesByEvent.containsKey(requiredEventType)
                || closeBizTypesByEvent.keySet().stream()
                .anyMatch(key -> key.eventType().equals(requiredEventType));
    }

    @Override
    public List<TodoCreateRule> createRules(Long appId) {
        List<TodoCreateRule> appRules = createRulesByApp.getOrDefault(
                Objects.requireNonNull(appId, "appId must not be null"), List.of());
        if (platformCreateRules.isEmpty()) {
            return appRules;
        }
        List<TodoCreateRule> combined = new ArrayList<>(appRules.size() + platformCreateRules.size());
        combined.addAll(appRules);
        combined.addAll(platformCreateRules);
        return List.copyOf(combined);
    }

    private static void registerPlatformCreateRules(
            Collection<TodoCreateRule> createRules,
            Map<String, TodoCreateRule> indexedByRuleCode,
            Map<String, TodoCreateRule> indexedByEvent,
            List<TodoCreateRule> platformRules
    ) {
        Objects.requireNonNull(createRules, "provider createRules must not be null");
        for (TodoCreateRule rule : createRules) {
            TodoCreateRule requiredRule = Objects.requireNonNull(rule, "create rule must not be null");
            if (indexedByRuleCode.putIfAbsent(requiredRule.ruleCode(), requiredRule) != null) {
                throw new IllegalStateException("Duplicate platform todo create rule code: " + requiredRule.ruleCode());
            }
            if (indexedByEvent.putIfAbsent(requiredRule.eventType(), requiredRule) != null) {
                throw new IllegalStateException("Duplicate platform todo create event: " + requiredRule.eventType());
            }
            platformRules.add(requiredRule);
        }
    }

    private static void registerPlatformCloseRules(
            Collection<TodoCloseRule> closeRules,
            Map<String, LinkedHashSet<String>> closeIndex
    ) {
        Objects.requireNonNull(closeRules, "provider closeRules must not be null");
        for (TodoCloseRule rule : closeRules) {
            TodoCloseRule requiredRule = Objects.requireNonNull(rule, "close rule must not be null");
            closeIndex.computeIfAbsent(requiredRule.eventType(), ignored -> new LinkedHashSet<>())
                    .add(requiredRule.bizType());
        }
    }

    private static void registerCreateRules(
            Long appId,
            Collection<TodoCreateRule> createRules,
            Map<CreateRuleCodeKey, TodoCreateRule> indexedByRuleCode,
            Map<CreateEventKey, TodoCreateRule> indexedByEvent,
            Map<Long, List<TodoCreateRule>> indexedByApp
    ) {
        Objects.requireNonNull(createRules, "provider createRules must not be null");
        for (TodoCreateRule rule : createRules) {
            TodoCreateRule requiredRule = Objects.requireNonNull(rule, "create rule must not be null");
            CreateRuleCodeKey ruleCodeKey = new CreateRuleCodeKey(appId, requiredRule.ruleCode());
            if (indexedByRuleCode.putIfAbsent(ruleCodeKey, requiredRule) != null) {
                throw new IllegalStateException("Duplicate todo create rule code: " + ruleCodeKey);
            }

            CreateEventKey eventKey = new CreateEventKey(appId, requiredRule.eventType());
            if (indexedByEvent.putIfAbsent(eventKey, requiredRule) != null) {
                throw new IllegalStateException("Duplicate todo create event: " + eventKey);
            }

            indexedByApp.computeIfAbsent(appId, ignored -> new ArrayList<>()).add(requiredRule);
        }
    }

    private static void registerCloseRules(
            Long appId,
            Collection<TodoCloseRule> closeRules,
            Map<CloseEventKey, LinkedHashSet<String>> closeIndex
    ) {
        Objects.requireNonNull(closeRules, "provider closeRules must not be null");
        for (TodoCloseRule rule : closeRules) {
            TodoCloseRule requiredRule = Objects.requireNonNull(rule, "close rule must not be null");
            closeIndex.computeIfAbsent(
                    new CloseEventKey(appId, requiredRule.eventType()),
                    ignored -> new LinkedHashSet<>()
            ).add(requiredRule.bizType());
        }
    }

    private record CreateEventKey(Long appId, String eventType) {
    }

    private record CreateRuleCodeKey(Long appId, String ruleCode) {
    }

    private record CloseEventKey(Long appId, String eventType) {
    }
}
