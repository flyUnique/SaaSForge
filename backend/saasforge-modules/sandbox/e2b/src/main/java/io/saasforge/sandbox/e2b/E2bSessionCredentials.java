package io.saasforge.sandbox.e2b;

import io.saasforge.sandbox.core.runtime.SandboxLeaseLostException;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.Objects;
import java.util.function.Function;

public final class E2bSessionCredentials implements AutoCloseable {

    private final String sandboxId;
    private final String domain;
    private final Instant physicalExpiresAt;
    private final long generation;
    private final String bindingDigest;
    private final Long tenantId;
    private final Long sourceAppId;
    private final Long logicalSandboxId;
    private byte[] envdAccessToken;
    private byte[] trafficToken;

    public E2bSessionCredentials(
            String sandboxId,
            String domain,
            String envdAccessToken,
            String trafficToken,
            Instant physicalExpiresAt,
            long generation,
            String bindingDigest,
            Long tenantId,
            Long sourceAppId,
            Long logicalSandboxId
    ) {
        this.sandboxId = requireText(sandboxId, "sandboxId");
        this.domain = requireText(domain, "domain");
        this.envdAccessToken = bytes(envdAccessToken, "envdAccessToken");
        this.trafficToken = bytes(trafficToken, "trafficToken");
        this.physicalExpiresAt = Objects.requireNonNull(physicalExpiresAt, "physicalExpiresAt must not be null");
        if (generation <= 0) {
            throw new IllegalArgumentException("generation must be positive");
        }
        this.generation = generation;
        if (bindingDigest == null || !bindingDigest.matches("^sha256:[0-9a-f]{64}$")) {
            throw new IllegalArgumentException("bindingDigest must be a sha256 digest");
        }
        this.bindingDigest = bindingDigest;
        this.tenantId = positive(tenantId, "tenantId");
        this.sourceAppId = positive(sourceAppId, "sourceAppId");
        this.logicalSandboxId = positive(logicalSandboxId, "logicalSandboxId");
    }

    public synchronized <T> T use(Function<View, T> action) {
        Objects.requireNonNull(action, "action must not be null");
        ensureOpen();
        return action.apply(new View(
                sandboxId,
                domain,
                new String(envdAccessToken, StandardCharsets.UTF_8),
                new String(trafficToken, StandardCharsets.UTF_8),
                physicalExpiresAt,
                generation,
                bindingDigest,
                tenantId,
                sourceAppId,
                logicalSandboxId));
    }

    public void requireBinding(
            E2bProviderBindingCodec.ValidatedBinding binding,
            SandboxRuntimeScope scope,
            Long sandboxId,
            Instant deadline
    ) {
        requireBinding(binding, scope, sandboxId, deadline, true);
    }

    public void requireBinding(
            E2bProviderBindingCodec.ValidatedBinding binding,
            SandboxRuntimeScope scope,
            Long sandboxId,
            Instant deadline,
            boolean requireDataPlaneLease
    ) {
        Objects.requireNonNull(binding, "binding must not be null");
        Objects.requireNonNull(scope, "scope must not be null");
        if (!binding.logicalSandboxId().equals(logicalSandboxId)
                || !bindingDigest.equals(binding.bindingDigest())
                || !scope.tenantId().equals(tenantId)
                || !scope.sourceAppId().equals(sourceAppId)
                || !sandboxId.equals(logicalSandboxId)) {
            throw new SandboxLeaseLostException("E2B session material does not match the trusted binding");
        }
        Objects.requireNonNull(deadline, "deadline must not be null");
        if (requireDataPlaneLease && !physicalExpiresAt.isAfter(deadline)) {
            throw new SandboxLeaseLostException("E2B physical session expires before the operation deadline");
        }
    }

    @Override
    public synchronized void close() {
        if (envdAccessToken != null) {
            Arrays.fill(envdAccessToken, (byte) 0);
            envdAccessToken = null;
        }
        if (trafficToken != null) {
            Arrays.fill(trafficToken, (byte) 0);
            trafficToken = null;
        }
    }

    @Override
    public String toString() {
        return "E2bSessionCredentials[sandboxId=" + sandboxId + ", domain=" + domain
                + ", tokens=REDACTED, physicalExpiresAt=" + physicalExpiresAt + ", generation=" + generation
                + ", bindingDigest=" + bindingDigest + ", tenantId=" + tenantId
                + ", sourceAppId=" + sourceAppId + ", logicalSandboxId=" + logicalSandboxId + "]";
    }

    private void ensureOpen() {
        if (envdAccessToken == null || trafficToken == null) {
            throw new IllegalStateException("E2B session credentials are closed");
        }
    }

    private static byte[] bytes(String value, String name) {
        return requireText(value, name).getBytes(StandardCharsets.UTF_8);
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    private static Long positive(Long value, String name) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }

    public record View(
            String sandboxId,
            String domain,
            String envdAccessToken,
            String trafficToken,
            Instant physicalExpiresAt,
            long generation,
            String bindingDigest,
            Long tenantId,
            Long sourceAppId,
            Long logicalSandboxId
    ) {
        @Override
        public String toString() {
            return "E2bSessionCredentials.View[sandboxId=" + sandboxId + ", domain=" + domain
                    + ", tokens=REDACTED, generation=" + generation + "]";
        }
    }
}
