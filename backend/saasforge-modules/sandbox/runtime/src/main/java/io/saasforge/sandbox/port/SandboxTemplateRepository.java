package io.saasforge.sandbox.port;


import io.saasforge.sandbox.core.metadata.SandboxTemplate;
import io.saasforge.sandbox.core.scope.SandboxAppMetadataScope;

import java.util.List;
import java.util.Optional;

public interface SandboxTemplateRepository {

    Optional<SandboxTemplate> findGlobalTemplateByCodeVersion(String code, int version);

    Optional<SandboxTemplate> findAppTemplateByCodeVersion(SandboxAppMetadataScope scope, String code, int version);

    List<SandboxTemplate> listEnabledGlobalTemplates();

    List<SandboxTemplate> listEnabledAppTemplates(SandboxAppMetadataScope scope);

    void insert(SandboxTemplate aggregate);
}
