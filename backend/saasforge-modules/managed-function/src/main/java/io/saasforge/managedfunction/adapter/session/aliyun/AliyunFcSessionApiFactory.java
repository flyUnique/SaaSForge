package io.saasforge.managedfunction.adapter.session.aliyun;

import io.saasforge.managedfunction.application.ManagedFunctionControlPlaneProfile;
import io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot;
import io.saasforge.managedfunction.port.ManagedFunctionSessionAuthority;

import java.time.Instant;

public interface AliyunFcSessionApiFactory {

    default AliyunFcSessionApi open(ManagedFunctionControlPlaneProfile profile, ManagedFunctionTargetSnapshot target,
            ManagedFunctionSessionAuthority authority, Instant deadline) throws Exception {
        if (authority != null) throw new IllegalArgumentException("Session authority is unsupported");
        return open(profile, target);
    }

    AliyunFcSessionApi open(
            ManagedFunctionControlPlaneProfile profile,
            ManagedFunctionTargetSnapshot target
    ) throws Exception;
}
