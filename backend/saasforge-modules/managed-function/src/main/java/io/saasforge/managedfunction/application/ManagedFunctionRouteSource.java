package io.saasforge.managedfunction.application;

import java.util.List;
import java.util.Optional;

public interface ManagedFunctionRouteSource {

    List<ManagedFunctionTargetSnapshot> targetSnapshots(long appId, String functionCode);

    Optional<ManagedFunctionRouteView> find(long appId, String functionCode);

    List<ManagedFunctionRouteView> list(long appId);

}
