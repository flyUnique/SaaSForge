package io.saasforge.ai.port;

import java.util.Optional;

/** Scoped recovery of an existing native model turn; lookup cannot execute a request. */
@FunctionalInterface
public interface AiNativeIdentityLookup {
    Optional<AiNativeModelRepository.Fact> findByIdentity(Long tenantId,Long sourceAppId,String callIdentity);
}
