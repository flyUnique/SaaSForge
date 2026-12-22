package io.saasforge.managedfunction.port;

import io.saasforge.managedfunction.application.ManagedFunctionSessionCapabilities;
import io.saasforge.managedfunction.application.ManagedFunctionSessionCommand;
import io.saasforge.managedfunction.application.ManagedFunctionSessionSelector;
import io.saasforge.managedfunction.application.ManagedFunctionSessionView;
import io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot;
import io.saasforge.managedfunction.domain.ManagedFunctionPlatform;

import java.util.List;
import java.time.Instant;

public interface ManagedFunctionSessionController {

    ManagedFunctionPlatform platform();

    ManagedFunctionSessionCapabilities capabilities(ManagedFunctionTargetSnapshot target);

    default ManagedFunctionSessionCapabilities capabilities(ManagedFunctionTargetSnapshot target, ManagedFunctionSessionAuthority authority) {
        if (authority != null) throw new IllegalArgumentException("Session authority is unsupported");
        return capabilities(target);
    }

    default void checkConnection(ManagedFunctionTargetSnapshot target, Instant deadline, ManagedFunctionSessionAuthority authority) {
        if (authority != null) throw new IllegalArgumentException("Session authority is unsupported");
        checkConnection(target, deadline);
    }

    /** Read-only authenticated control-plane probe; static capabilities are not connectivity evidence. */
    void checkConnection(ManagedFunctionTargetSnapshot target, Instant deadline);

    ManagedFunctionSessionView create(ManagedFunctionSessionCommand command);

    ManagedFunctionSessionView inspect(ManagedFunctionSessionSelector selector);

    List<ManagedFunctionSessionView> list(ManagedFunctionSessionSelector selector);

    ManagedFunctionSessionView updateLease(ManagedFunctionSessionCommand command);

    ManagedFunctionSessionView pause(ManagedFunctionSessionCommand command);

    ManagedFunctionSessionView resume(ManagedFunctionSessionCommand command);

    ManagedFunctionSessionView terminate(ManagedFunctionSessionCommand command);
}
