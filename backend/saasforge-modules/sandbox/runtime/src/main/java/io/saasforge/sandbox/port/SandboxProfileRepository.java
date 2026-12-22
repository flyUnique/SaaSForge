package io.saasforge.sandbox.port;


import io.saasforge.sandbox.core.metadata.SandboxProfile;
import io.saasforge.sandbox.core.scope.SandboxAppMetadataScope;

import java.util.List;
import java.util.Optional;

public interface SandboxProfileRepository {

    Optional<SandboxProfile> findGlobalProfileByCodeVersion(String code, int version);

    Optional<SandboxProfile> findAppProfileByCodeVersion(SandboxAppMetadataScope scope, String code, int version);

    List<SandboxProfile> listGlobalProfiles();

    List<SandboxProfile> listAppProfiles(SandboxAppMetadataScope scope);

    void insert(SandboxProfile aggregate);
}
