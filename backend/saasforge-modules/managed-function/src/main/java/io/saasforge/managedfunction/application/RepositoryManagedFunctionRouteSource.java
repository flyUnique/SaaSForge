package io.saasforge.managedfunction.application;

import io.saasforge.managedfunction.port.ManagedFunctionRouteRepository;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Resolves mutable effective routing from the authoritative store on every invocation. */
public final class RepositoryManagedFunctionRouteSource implements ManagedFunctionRouteSource {
    private final ManagedFunctionRouteRepository repository;

    public RepositoryManagedFunctionRouteSource(ManagedFunctionRouteRepository repository) {
        this.repository = Objects.requireNonNull(repository);
    }

    @Override public List<ManagedFunctionTargetSnapshot> targetSnapshots(long appId, String functionCode) {
        return find(appId, functionCode).map(ManagedFunctionRouteView::targets).orElseGet(List::of);
    }

    @Override public Optional<ManagedFunctionRouteView> find(long appId, String functionCode) {
        requireApp(appId);
        if (functionCode == null || functionCode.isBlank() || !functionCode.equals(functionCode.trim())) {
            throw new IllegalArgumentException("Valid function code required");
        }
        return repository.findByAppIdAndFunctionCode(appId, functionCode);
    }

    @Override public List<ManagedFunctionRouteView> list(long appId) {
        requireApp(appId);
        return List.copyOf(repository.listByAppId(appId));
    }

    private static void requireApp(long appId) {
        if (appId <= 0) throw new IllegalArgumentException("App context required");
    }
}
