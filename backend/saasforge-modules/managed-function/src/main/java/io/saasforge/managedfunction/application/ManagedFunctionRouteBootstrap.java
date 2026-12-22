package io.saasforge.managedfunction.application;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.managedfunction.autoconfigure.ManagedFunctionProperties;
import io.saasforge.managedfunction.port.ManagedFunctionRouteRepository;
import org.springframework.beans.factory.InitializingBean;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

public final class ManagedFunctionRouteBootstrap implements InitializingBean {

    private final ManagedFunctionProperties properties;
    private final ManagedFunctionRouteRepository repository;
    private final ManagedFunctionRouteValidator validator;
    private final Clock clock;

    public ManagedFunctionRouteBootstrap(
            ManagedFunctionProperties properties,
            ManagedFunctionRouteRepository repository,
            ManagedFunctionRouteValidator validator,
            Clock clock
    ) {
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.validator = Objects.requireNonNull(validator, "validator must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    public void afterPropertiesSet() {
        properties.getLogicalFunctions().forEach((functionCode, logicalFunction) -> {
            List<ManagedFunctionTargetSnapshot> targets = properties.targetSnapshots(functionCode);
            validator.validate(
                    logicalFunction.getRouteConfigVersion(),
                    targets.stream().map(ManagedFunctionRouteBootstrap::toDraft).toList()
            );
            Instant now = clock.instant();
            repository.insertIfAbsent(
                    new ManagedFunctionRouteView(
                            MetadataScope.GLOBAL,
                            null,
                            functionCode,
                            logicalFunction.getRouteConfigVersion(),
                            now,
                            0,
                            targets
                    ),
                    null
            );
        });
    }

    private static ManagedFunctionRouteValidator.TargetDraft toDraft(
            ManagedFunctionTargetSnapshot target
    ) {
        return new ManagedFunctionRouteValidator.TargetDraft(
                target.code(),
                target.platform(),
                target.transport(),
                target.invocationMode(),
                target.weight(),
                target.enabled(),
                target.controlPlaneProfileCode(),
                target.region(),
                target.functionName(),
                target.qualifier(),
                target.endpoint(),
                target.sessionRouting(),
                target.timeout()
        );
    }
}
