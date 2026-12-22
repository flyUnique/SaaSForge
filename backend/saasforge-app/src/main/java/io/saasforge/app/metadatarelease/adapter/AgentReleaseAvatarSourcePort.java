package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.agent.application.definition.AgentReleaseInstallationService;
import io.saasforge.app.metadatarelease.adapter.file.ReleaseFileSourceProvider;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;

/** The file module must authorize the selected native release and exact avatar role before describing content. */
@FunctionalInterface
public interface AgentReleaseAvatarSourcePort {
    ReleaseFileSourceProvider.SourceFile describe(ReleaseAccess original, AgentReleaseInstallationService.Source source);
}
