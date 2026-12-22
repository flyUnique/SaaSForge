package io.saasforge.app.metadatarelease.adapter.binding;

import io.saasforge.contract.application.ContractSigningIdentityApplicationService;
import io.saasforge.contract.application.ContractSigningIdentityCatalog;
import io.saasforge.contract.domain.ContractSigningCapacity;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.BindingScope;
import io.saasforge.metadatarelease.core.model.ResolvedBinding;
import io.saasforge.metadatarelease.core.model.ValidationIssue;
import io.saasforge.metadatarelease.core.model.ValidationReport;
import io.saasforge.metadatarelease.port.EnvironmentBindingResolver;
import io.saasforge.security.PrincipalType;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Safe native identity references; paired signing and eSign readiness are checked by the contract gate. */
public final class SigningBindingResolver implements EnvironmentBindingResolver {
    private final BindingValue.Kind kind;
    private final ContractSigningIdentityApplicationService identities;
    private final Clock clock;
    private final PortableArtifactJson json = new PortableArtifactJson();

    public SigningBindingResolver(BindingValue.Kind kind, ContractSigningIdentityApplicationService identities, Clock clock) {
        if (kind != BindingValue.Kind.SIGNING_ENTITY && kind != BindingValue.Kind.SIGNING_SIGNER && kind != BindingValue.Kind.SIGNING_SEAL)
            throw new IllegalArgumentException("invalid signing binding kind");
        this.kind = kind; this.identities = Objects.requireNonNull(identities); this.clock = Objects.requireNonNull(clock);
    }
    @Override public java.util.Set<String> requiredPermissions() { return java.util.Set.of("contract:signing-identity:read"); }
    @Override public BindingValue.Kind kind() { return kind; }

    @Override
    public BindingCandidatePage candidates(BindingScope scope, EnvironmentRequirement requirement, CandidateQuery query) {
        var access = scope.access();
        return BindingCandidatePage.slice(available(access, requirement).stream().filter(c -> query.search().isEmpty()
                || c.label().contains(query.search())).toList(), query);
    }

    @Override
    public ResolvedBinding resolve(BindingScope scope, EnvironmentRequirement requirement, BindingValue value) {
        var access = scope.access();
        if (!(value instanceof BindingValue.SigningReference reference) || reference.kind() != kind)
            throw new IllegalArgumentException("ENVIRONMENT_BINDING_KIND_MISMATCH");
        var selected = available(access, requirement).stream().filter(c -> c.value().equals(value)).findFirst().orElseThrow(SigningBindingResolver::unavailable);
        return new ResolvedBinding(value, selected.targetConfigRevision(), json.digestValue(Map.of("appId", access.appId().toString(),
                "kind", kind.name(), "id", reference.resourceId().toString(), "revision", selected.targetConfigRevision())));
    }

    @Override
    public ValidationReport revalidate(BindingScope scope, EnvironmentRequirement requirement, ResolvedBinding binding) {
        var access = scope.access();
        try {
            var current = resolve(scope, requirement, binding.value());
            return new ValidationReport(current.equals(binding) ? List.of() : List.of(new ValidationIssue(
                    "RELEASE_TARGET_SIGNING_CHANGED", requirement.logicalKey(), "value")), current.targetEvidenceDigest());
        } catch (IllegalArgumentException exception) {
            return new ValidationReport(List.of(new ValidationIssue("RELEASE_TARGET_SIGNING_UNAVAILABLE", requirement.logicalKey(), "value")),
                    json.digestValue("RELEASE_TARGET_SIGNING_UNAVAILABLE"));
        }
    }

    private List<BindingCandidate> available(ReleaseAccess access, EnvironmentRequirement requirement) {
        if (access.actor().type() != PrincipalType.SYS_USER || !access.securityContext().hasPermission("contract:signing-identity:read"))
            throw new IllegalArgumentException("RELEASE_TARGET_SIGNING_DENIED");
        String field = switch (kind) { case SIGNING_ENTITY -> "jurisdiction"; case SIGNING_SIGNER -> "capacity"; case SIGNING_SEAL -> "purpose"; default -> throw new AssertionError(); };
        String contract = BindingContracts.text(BindingContracts.read(requirement, Set.of("schemaVersion", field)), field);
        var catalog = identities.listCatalog(access.securityContext(), false);
        var activeEntities = catalog.entities().stream().filter(e -> "ACTIVE".equals(e.status()))
                .collect(java.util.stream.Collectors.toMap(ContractSigningIdentityCatalog.SigningEntitySummary::id, e -> e));
        List<BindingCandidate> available = new ArrayList<>();
        switch (kind) {
            case SIGNING_ENTITY -> activeEntities.values().stream().filter(e -> e.jurisdiction().equals(contract)).forEach(e ->
                    available.add(candidate(e.id(), e.entityCode(), Map.of("version", e.versionNo(), "jurisdiction", e.jurisdiction()))));
            case SIGNING_SIGNER -> {
                var capacity = ContractSigningCapacity.valueOf(contract);
                Instant now = clock.instant();
                var profiles = catalog.signers().stream().filter(profile -> "ACTIVE".equals(profile.status()))
                        .collect(java.util.stream.Collectors.toMap(ContractSigningIdentityCatalog.SignerProfileSummary::id, profile -> profile));
                for (var authorization : catalog.authorizations()) {
                    if (authorization.capacity() != capacity || !"ACTIVE".equals(authorization.authorizationStatus())
                            || !profiles.containsKey(authorization.signerProfileId()) || !activeEntities.containsKey(authorization.signingEntityId())
                            || authorization.effectiveFrom() != null && now.isBefore(authorization.effectiveFrom())
                            || authorization.effectiveTo() != null && !now.isBefore(authorization.effectiveTo())) continue;
                    var signer = profiles.get(authorization.signerProfileId());
                    var entity = activeEntities.get(authorization.signingEntityId());
                    Map<String, Object> facts = new LinkedHashMap<>();
                    facts.put("authorizationId", authorization.id().toString()); facts.put("authorizationVersion", authorization.versionNo());
                    facts.put("capacity", authorization.capacity().name()); facts.put("entityId", entity.id().toString()); facts.put("entityVersion", entity.versionNo());
                    facts.put("signerProfileId", signer.id().toString()); facts.put("signerVersion", signer.versionNo());
                    facts.put("effectiveFrom", authorization.effectiveFrom() == null ? null : authorization.effectiveFrom().toString());
                    facts.put("effectiveTo", authorization.effectiveTo() == null ? null : authorization.effectiveTo().toString());
                    available.add(candidate(authorization.id(), signer.signerCode() + " / " + entity.entityCode(), facts));
                }
            }
            case SIGNING_SEAL -> catalog.seals().stream().filter(s -> "ACTIVE".equals(s.status()) && s.purpose().equals(contract)
                    && activeEntities.containsKey(s.signingEntityId())).forEach(s -> available.add(candidate(s.id(), s.sealCode(),
                            Map.of("version", s.versionNo(), "entityId", s.signingEntityId().toString(),
                                    "entityVersion", activeEntities.get(s.signingEntityId()).versionNo(), "purpose", s.purpose()))));
            default -> throw new AssertionError();
        }
        return available.stream().sorted(Comparator.comparing(BindingCandidate::label)).toList();
    }
    private BindingCandidate candidate(Long id, String code, Map<String, Object> facts) {
        return new BindingCandidate(new BindingValue.SigningReference(kind, id), code, json.digestValue(facts));
    }
    private static IllegalArgumentException unavailable() { return new IllegalArgumentException("RELEASE_TARGET_SIGNING_UNAVAILABLE"); }
}
