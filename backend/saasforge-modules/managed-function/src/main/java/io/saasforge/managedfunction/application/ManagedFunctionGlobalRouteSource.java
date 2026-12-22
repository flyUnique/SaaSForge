package io.saasforge.managedfunction.application;

import java.util.List;

public interface ManagedFunctionGlobalRouteSource {

    List<ManagedFunctionTargetSnapshot> targetSnapshots(String functionCode);
}
