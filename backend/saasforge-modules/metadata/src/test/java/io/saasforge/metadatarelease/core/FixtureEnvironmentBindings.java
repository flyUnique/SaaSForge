package io.saasforge.metadatarelease.core;

import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.BindingScope;
import io.saasforge.metadatarelease.core.model.ResolvedBinding;
import io.saasforge.metadatarelease.core.model.ValidationReport;
import io.saasforge.metadatarelease.port.EnvironmentBindingResolver;
import java.util.List;

/** Controlled resolver for coordinator tests; native authorization has separate app tests. */
public final class FixtureEnvironmentBindings {
    private FixtureEnvironmentBindings() { }
    public static BindingScope scope(ReleaseAccess access) {
        return new BindingScope(access, new io.saasforge.metadata.installation.NativeMetadataOwner(io.saasforge.metadata.MetadataScope.APP, access.appId(), null), EnvironmentBindingService.BIND_PERMISSION);
    }
    public static EnvironmentRequirement requirement(String logicalKey) {
        return new EnvironmentRequirement(logicalKey, "EXCHANGE_DATA_SOURCE", "{}", new PortableArtifactJson().digest("{}"));
    }
    public static EnvironmentBindingRegistry registry() {
        return new EnvironmentBindingRegistry(List.of(new EnvironmentBindingResolver() {
            @Override public BindingValue.Kind kind() { return BindingValue.Kind.EXCHANGE_DATA_SOURCE; }
            @Override public BindingCandidatePage candidates(BindingScope scope, EnvironmentRequirement r, CandidateQuery q) { return new BindingCandidatePage(List.of(), null); }
            @Override public ResolvedBinding resolve(BindingScope scope, EnvironmentRequirement r, BindingValue v) {
                var source = (BindingValue.DataSource) v;
                return new ResolvedBinding(v, source.configRevisionId().toString(), "e".repeat(64));
            }
            @Override public ValidationReport revalidate(BindingScope scope, EnvironmentRequirement r, ResolvedBinding b) {
                return new ValidationReport(List.of(), "e".repeat(64));
            }
        }), org.mockito.Mockito.mock(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class));
    }
}
