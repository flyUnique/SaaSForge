package io.saasforge.sandbox.application;

import io.saasforge.sandbox.core.runtime.SandboxProtocolException;

/** Frozen metadata expectations; this value carries no execution authorization. */
public record SandboxMetadataSelection(String templateDigest, String profileDigest, String providerRouteDigest) {
    public SandboxMetadataSelection {
        requireDigest(templateDigest);
        requireDigest(profileDigest);
        requireDigest(providerRouteDigest);
    }

    public void requireMatches(String template, String profile, String route) {
        if (!templateDigest.equals(template) || !profileDigest.equals(profile) || !providerRouteDigest.equals(route)) {
            throw new SandboxProtocolException("sandbox selected metadata differs from the frozen target");
        }
    }

    private static void requireDigest(String value) {
        if (value == null || !value.matches("sha256:[a-f0-9]{64}")) {
            throw new IllegalArgumentException("invalid sandbox selected metadata digest");
        }
    }
}
