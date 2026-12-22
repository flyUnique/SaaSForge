package io.saasforge.sandbox.core.scope;

import io.saasforge.metadata.MetadataScope;

import java.util.Objects;

/** Exact metadata selections; APP is always resolved from the trusted runtime source App. */
public record SandboxResourceScopes(MetadataScope template, MetadataScope profile, MetadataScope providerRoute) {
    public SandboxResourceScopes {
        Objects.requireNonNull(template, "template scope");
        Objects.requireNonNull(profile, "profile scope");
        Objects.requireNonNull(providerRoute, "providerRoute scope");
    }
}
