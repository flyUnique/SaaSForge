package io.saasforge.managedfunction.application;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.managedfunction.application.ManagedFunctionRouteValidator.TargetDraft;
import io.saasforge.managedfunction.port.ManagedFunctionRouteRepository;

import java.time.Clock;
import java.util.List;
import java.util.Objects;

public final class ManagedFunctionRoutePublisher {

    private final ManagedFunctionRouteRepository repository;
    private final ManagedFunctionRouteValidator validator;
    private final Clock clock;

    public ManagedFunctionRoutePublisher(
            ManagedFunctionRouteRepository repository,
            ManagedFunctionRouteValidator validator,
            Clock clock
    ) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.validator = Objects.requireNonNull(validator, "validator must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public ManagedFunctionRouteView publish(
            long appId,
            String currentFunctionCode,
            String nextFunctionCode,
            MetadataScope scope,
            String routeConfigVersion,
            List<TargetDraft> targets,
            long expectedVersionNo,
            Long actorUserId
    ) {
        Objects.requireNonNull(scope, "scope must not be null");
        validator.validate(routeConfigVersion, targets);
        String validatedCurrentCode = requireFunctionCode(currentFunctionCode);
        String validatedNextCode = requireFunctionCode(nextFunctionCode);
        return repository.findByAppIdAndFunctionCode(appId, validatedCurrentCode)
                .map(current -> replaceExisting(
                        current,
                        appId,
                        validatedCurrentCode,
                        validatedNextCode,
                        scope,
                        routeConfigVersion,
                        targets,
                        expectedVersionNo,
                        actorUserId
                ))
                .orElseGet(() -> createNew(
                        appId,
                        validatedCurrentCode,
                        validatedNextCode,
                        scope,
                        routeConfigVersion,
                        targets,
                        expectedVersionNo,
                        actorUserId
                ));
    }

    private ManagedFunctionRouteView createNew(
            long appId,
            String currentFunctionCode,
            String nextFunctionCode,
            MetadataScope scope,
            String routeConfigVersion,
            List<TargetDraft> targets,
            long expectedVersionNo,
            Long actorUserId
    ) {
        if (!currentFunctionCode.equals(nextFunctionCode)) {
            throw new IllegalArgumentException(
                    "managed function create path functionCode must match request functionCode");
        }
        if (expectedVersionNo != 0L) {
            throw new ManagedFunctionRouteConflictException(nextFunctionCode);
        }
        ManagedFunctionRouteView created = new ManagedFunctionRouteView(
                scope,
                appIdFor(scope, appId),
                nextFunctionCode,
                routeConfigVersion,
                clock.instant(),
                0L,
                targets.stream()
                        .map(target -> target.toSnapshot(routeConfigVersion))
                        .toList()
        );
        ManagedFunctionRouteView persisted = repository.insertIfAbsent(created, actorUserId);
        if (!persisted.routeConfigVersion().equals(routeConfigVersion) || persisted.versionNo() != 0L) {
            throw new ManagedFunctionRouteConflictException(nextFunctionCode);
        }
        return persisted;
    }

    private ManagedFunctionRouteView replaceExisting(
            ManagedFunctionRouteView current,
            long appId,
            String currentFunctionCode,
            String nextFunctionCode,
            MetadataScope scope,
            String routeConfigVersion,
            List<TargetDraft> targets,
            long expectedVersionNo,
            Long actorUserId
    ) {
        if (current.routeConfigVersion().equals(routeConfigVersion)) {
            throw new ManagedFunctionRouteConflictException(currentFunctionCode);
        }

        ManagedFunctionRouteView replacement = new ManagedFunctionRouteView(
                scope,
                appIdFor(scope, appId),
                nextFunctionCode,
                routeConfigVersion,
                clock.instant(),
                expectedVersionNo + 1,
                targets.stream()
                        .map(target -> target.toSnapshot(routeConfigVersion))
                        .toList()
        );
        ManagedFunctionRouteView published =
                repository.replace(
                        replacement,
                        current.scope(),
                        current.appId(),
                        currentFunctionCode,
                        expectedVersionNo,
                        actorUserId
                );
        return published;
    }

    public void delete(long appId, String functionCode, long expectedVersionNo) {
        String validatedFunctionCode = requireFunctionCode(functionCode);
        ManagedFunctionRouteView current = repository
                .findByAppIdAndFunctionCode(appId, validatedFunctionCode)
                .orElseThrow(() -> new ManagedFunctionRouteConflictException(validatedFunctionCode));
        if (current.versionNo() != expectedVersionNo) {
            throw new ManagedFunctionRouteConflictException(validatedFunctionCode);
        }
        repository.delete(current.scope(), current.appId(), validatedFunctionCode, expectedVersionNo);
    }

    private static Long appIdFor(MetadataScope scope, long appId) {
        return scope == MetadataScope.GLOBAL ? null : appId;
    }

    private static String requireFunctionCode(String functionCode) {
        if (functionCode == null || functionCode.isBlank()) {
            throw new IllegalArgumentException("functionCode must not be blank");
        }
        if (!functionCode.equals(functionCode.trim())) {
            throw new IllegalArgumentException("functionCode must not have surrounding whitespace");
        }
        return functionCode;
    }
}
