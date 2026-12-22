package io.saasforge.managedfunction.port;

import io.saasforge.managedfunction.application.ManagedFunctionControlPlaneProfile;
import io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot;

public interface ManagedFunctionControlPlaneProfileResolver {

    ManagedFunctionControlPlaneProfile require(ManagedFunctionTargetSnapshot target);
}
