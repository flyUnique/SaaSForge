package io.saasforge.cache.application;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.cache.core.CachePolicy;
import io.saasforge.cache.core.CachePolicyRecord;
import io.saasforge.cache.core.CacheSceneRegistry;
import io.saasforge.cache.port.CachePolicyGlobalDefaultPort;
import io.saasforge.cache.port.CachePolicyRepository;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatachange.application.MetadataWriteTransaction;
import io.saasforge.security.SecurityContext;
import java.util.Objects;

public final class RegisteredCachePolicyGlobalDefault implements CachePolicyGlobalDefaultPort {
    private final CacheSceneRegistry scenes;
    private final CachePolicyRepository repository;
    private final MetadataOwnerAuthorizationPort ownership;
    private final boolean redisAvailable;

    public RegisteredCachePolicyGlobalDefault(CacheSceneRegistry scenes, CachePolicyRepository repository,
            MetadataOwnerAuthorizationPort ownership, boolean redisAvailable) {
        this.scenes = Objects.requireNonNull(scenes);
        this.repository = Objects.requireNonNull(repository);
        this.ownership = Objects.requireNonNull(ownership);
        this.redisAvailable = redisAvailable;
    }
    @Override public CachePolicy requireLegalDefault(SecurityContext original, String scene) {
        ownership.requireAllowed(original, new NativeMetadataOwner(MetadataScope.GLOBAL, null, null), "cache:policy:restore");
        var definition = scenes.require(scene);
        if (definition.defaultPolicy().mode() != io.saasforge.cache.core.CacheMode.OFF) {
            definition.defaultPolicy().validate(definition, redisAvailable);
        }
        return definition.defaultPolicy();
    }
    @Override public void restoreDefault(SecurityContext original, String scene, CachePolicyRecord expectedRuntime) {
        MetadataWriteTransaction.requireWriteTransaction();
        requireLegalDefault(original, scene);
        if (!Objects.equals(repository.findGlobal(scene).orElse(null), expectedRuntime)) {
            throw new ApplicationException(ErrorType.CONFLICT, "CACHE_POLICY_VERSION_CONFLICT", "Global cache policy changed");
        }
        if (expectedRuntime != null) repository.delete(expectedRuntime);
    }
}
