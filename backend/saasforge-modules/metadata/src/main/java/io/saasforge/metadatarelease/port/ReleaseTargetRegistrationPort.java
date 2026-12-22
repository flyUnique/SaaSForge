package io.saasforge.metadatarelease.port;

import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.ReleasePromotionService.Publication;
import io.saasforge.metadatarelease.port.ReleasePromotionRepository.TargetRecord;

import java.net.URI;

public interface ReleaseTargetRegistrationPort {

    TargetRecord create(ReleaseAccess access, String targetCode, String targetEnvironmentId, URI serviceBaseUri,
            Long credentialId);

    TargetRecord replace(ReleaseAccess access, TargetRecord target, Long credentialId);

    default void requireLocalReplay(Publication publication) { }

    default void retireDrained(Publication publication) { }
}
