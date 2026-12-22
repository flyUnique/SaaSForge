package io.saasforge.managedfunction.adapter.binding;

import io.saasforge.managedfunction.application.ManagedFunctionGlobalRouteSource;
import io.saasforge.managedfunction.application.ManagedFunctionRouteBinding;
import io.saasforge.managedfunction.application.ManagedFunctionRouteBindingService;
import io.saasforge.managedfunction.application.ManagedFunctionRoutePlan;
import io.saasforge.managedfunction.application.ManagedFunctionRouteReference;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.application.ManagedFunctionRouteSelector;
import io.saasforge.managedfunction.application.ManagedFunctionRouteSource;
import io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class DefaultManagedFunctionRouteBindingService implements ManagedFunctionRouteBindingService {

    private final ManagedFunctionRouteSource routeSource;
    private final ManagedFunctionRouteSelector routeSelector;
    private final Optional<ManagedFunctionGlobalRouteSource> globalRouteSource;

    public DefaultManagedFunctionRouteBindingService(
            ManagedFunctionRouteSource routeSource,
            ManagedFunctionRouteSelector routeSelector,
            Optional<ManagedFunctionGlobalRouteSource> globalRouteSource
    ) {
        this.routeSource = Objects.requireNonNull(routeSource, "routeSource must not be null");
        this.routeSelector = Objects.requireNonNull(routeSelector, "routeSelector must not be null");
        this.globalRouteSource = Objects.requireNonNull(globalRouteSource, "globalRouteSource must not be null");
    }

    @Override
    public ManagedFunctionRouteBinding bind(
            ManagedFunctionRouteReference routeReference,
            String functionCode,
            String affinityKey
    ) {
        Objects.requireNonNull(routeReference, "routeReference must not be null");
        requireText(functionCode, "functionCode");
        requireText(affinityKey, "affinityKey");
        List<ManagedFunctionTargetSnapshot> targets = targets(routeReference, functionCode);
        ManagedFunctionRoutePlan plan = routeSelector.select(functionCode, affinityKey, InvocationMode.SYNC, targets);
        ManagedFunctionTargetSnapshot target = plan.primary();
        return new ManagedFunctionRouteBinding(
                routeReference,
                functionCode,
                affinityKey,
                plan.routeConfigVersion(),
                target,
                digest(routeReference, functionCode, affinityKey, plan.routeConfigVersion(), target)
        );
    }

    private List<ManagedFunctionTargetSnapshot> targets(
            ManagedFunctionRouteReference routeReference,
            String functionCode
    ) {
        if (routeReference.scope() == MetadataScope.APP) {
            return routeSource.targetSnapshots(routeReference.appId(), functionCode);
        }
        ManagedFunctionGlobalRouteSource source = globalRouteSource.orElseThrow(() ->
                new IllegalStateException("GLOBAL managed function route source is not configured"));
        return source.targetSnapshots(functionCode);
    }

    private static String digest(
            ManagedFunctionRouteReference routeReference,
            String functionCode,
            String affinityKey,
            String routeConfigVersion,
            ManagedFunctionTargetSnapshot target
    ) {
        MessageDigest digest = sha256();
        update(digest, routeReference.scope().name());
        update(digest, routeReference.appId() == null ? "" : routeReference.appId().toString());
        update(digest, functionCode);
        update(digest, affinityKey);
        update(digest, routeConfigVersion);
        update(digest, target.code());
        update(digest, target.transport().name());
        update(digest, target.invocationMode().name());
        update(digest, Integer.toString(target.weight()));
        update(digest, Boolean.toString(target.enabled()));
        update(digest, nullToEmpty(target.region()));
        update(digest, nullToEmpty(target.functionName()));
        update(digest, nullToEmpty(target.qualifier()));
        update(digest, target.endpoint() == null ? "" : target.endpoint().toString());
        update(digest, target.timeout().toString());
        update(digest, target.routeConfigVersion());
        return HexFormat.of().formatHex(digest.digest());
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private static void update(MessageDigest digest, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(bytes.length).array());
        digest.update(bytes);
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("managed function route binding " + field + " is required");
        }
        if (!value.equals(value.trim())) {
            throw new IllegalArgumentException(
                    "managed function route binding " + field + " must not have surrounding whitespace");
        }
    }
}
