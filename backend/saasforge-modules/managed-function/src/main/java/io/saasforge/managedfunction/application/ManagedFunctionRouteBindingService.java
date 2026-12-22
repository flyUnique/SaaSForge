package io.saasforge.managedfunction.application;

public interface ManagedFunctionRouteBindingService {

    ManagedFunctionRouteBinding bind(
            ManagedFunctionRouteReference routeReference,
            String functionCode,
            String affinityKey
    );
}
