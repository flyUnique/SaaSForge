package io.saasforge.credential.port;

import io.saasforge.credential.core.model.CredentialScope;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface CredentialRetentionScanPort {
    record Candidate(Long credentialId,Instant eligibleAt) { }
    List<Candidate> scan(CredentialScope scope,Instant now,Instant afterTime,Long afterId,int limit);
    List<Candidate> scanAppOwners(Instant now, Instant afterTime, Long afterId, int limit);
    Optional<CredentialScope> findAppOwner(Long credentialId);
}
