package io.saasforge.dataexchange.application.security;

import io.saasforge.dataexchange.domain.query.QueryDataScopeGuardProfile;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

import java.util.LinkedHashMap;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class DataScopeGuardProfileRegistry {

    private final Map<String, DataScopeGuardProfile> profiles;

    public DataScopeGuardProfileRegistry(List<DataScopeGuardProfile> profiles) {
        Objects.requireNonNull(profiles, "profiles must not be null");
        LinkedHashMap<String, DataScopeGuardProfile> registered = new LinkedHashMap<>();
        for (DataScopeGuardProfile profile : profiles) {
            Objects.requireNonNull(profile, "profile must not be null");
            if (profile.code() == null || profile.code().isBlank()) {
                throw new IllegalArgumentException("profile code must not be blank");
            }
            if (registered.putIfAbsent(profile.code(), profile) != null) {
                throw new IllegalArgumentException("duplicate data scope guard profile " + profile.code());
            }
        }
        this.profiles = Map.copyOf(registered);
    }

    public static DataScopeGuardProfileRegistry firstPhase() {
        return new DataScopeGuardProfileRegistry(List.of(new FirstPhaseProfile()));
    }

    public DataScopeGuardProfile require(String code) {
        DataScopeGuardProfile profile = profiles.get(code);
        if (profile == null) {
            throw new IllegalArgumentException("data scope guard profile is not registered: " + code);
        }
        return profile;
    }

    public DataScopeGuardProfile firstPhaseProfile() {
        return require(QueryDataScopeGuardProfile.FIRST_PHASE_V1.code());
    }

    private static final class FirstPhaseProfile implements DataScopeGuardProfile {

        private static final Set<DataScopeType> SUPPORTED = Set.of(
                DataScopeType.ALL,
                DataScopeType.DEPARTMENT,
                DataScopeType.SELF
        );

        @Override
        public String code() {
            return QueryDataScopeGuardProfile.FIRST_PHASE_V1.code();
        }

        @Override
        public Set<DataScopeType> supportedTypes() {
            return SUPPORTED;
        }

        @Override
        public void validateRequiredContext(
                DataScopeType type,
                SecurityContext context,
                List<String> bindingIds
        ) {
            Objects.requireNonNull(type, "type must not be null");
            Objects.requireNonNull(context, "context must not be null");
            Objects.requireNonNull(bindingIds, "bindingIds must not be null");
            if (!SUPPORTED.contains(type)) {
                throw new IllegalArgumentException("guard profile " + code() + " does not support " + type);
            }
            switch (type) {
                case ALL -> requireNoBindings(type, bindingIds);
                case DEPARTMENT -> {
                    requireNoBindings(type, bindingIds);
                    if (context.orgIds().isEmpty()) {
                        throw new IllegalArgumentException("DEPARTMENT requires orgIds");
                    }
                }
                case SELF -> {
                    requireNoBindings(type, bindingIds);
                    if (context.actor().actorType() != PrincipalType.SYS_USER
                            || context.actor().actorId() <= 0) {
                        throw new IllegalArgumentException("SELF requires a trusted SYS_USER principal");
                    }
                }
                default -> throw new IllegalArgumentException(
                        "guard profile " + code() + " does not support " + type
                );
            }
        }

        @Override
        public Map<String, Object> trustedParameters(CanonicalDataScopeSet scopes) {
            Objects.requireNonNull(scopes, "scopes must not be null");
            boolean all = scopes.grants().stream()
                    .anyMatch(grant -> grant.scopeType() == DataScopeType.ALL);
            boolean self = scopes.grants().stream()
                    .anyMatch(grant -> grant.scopeType() == DataScopeType.SELF);
            boolean department = scopes.grants().stream()
                    .anyMatch(grant -> grant.scopeType() == DataScopeType.DEPARTMENT);
            LinkedHashMap<String, Object> parameters = new LinkedHashMap<>();
            parameters.put("__allScope", all);
            parameters.put("__principalId", self ? scopes.principalId() : null);
            parameters.put("__orgIds", department ? scopes.orgIds() : List.of());
            parameters.put("__positionIds", scopes.positionIds());
            return Collections.unmodifiableMap(parameters);
        }

        private static void requireNoBindings(DataScopeType type, List<String> bindingIds) {
            if (bindingIds.stream().anyMatch(Objects::nonNull)) {
                throw new IllegalArgumentException(type + " must not define bindingIds");
            }
        }
    }
}
