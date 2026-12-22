package io.saasforge.metadatarelease.port;

import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.RevertItemPlan;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;

import java.util.List;

public interface MetadataApplicationUsagePort {
    void requireRestorable(ReleaseAccess access, List<RevertItemPlan> items);
}
