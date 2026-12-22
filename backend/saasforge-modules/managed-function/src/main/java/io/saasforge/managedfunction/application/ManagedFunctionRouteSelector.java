package io.saasforge.managedfunction.application;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.managedfunction.domain.InvocationMode;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public class ManagedFunctionRouteSelector {

    public ManagedFunctionRoutePlan select(
            String functionCode,
            String invocationCode,
            InvocationMode invocationMode,
            List<ManagedFunctionTargetSnapshot> targets
    ) {
        Objects.requireNonNull(invocationMode, "invocationMode must not be null");
        if (targets == null || targets.stream().noneMatch(target -> target.invocationMode() == invocationMode)) {
            throw new IllegalArgumentException("managed function route has no target for invocationMode " + invocationMode);
        }
        return select(functionCode, invocationCode,
                targets.stream().filter(target -> target.invocationMode() == invocationMode).toList());
    }

    public ManagedFunctionRoutePlan select(
            String functionCode,
            String invocationCode,
            List<ManagedFunctionTargetSnapshot> targets
    ) {
        requireUnpaddedText(functionCode, "functionCode");
        requireUnpaddedText(invocationCode, "invocationCode");
        if (targets == null || targets.isEmpty()) {
            throw new IllegalArgumentException("managed function targets must not be empty");
        }
        Set<String> targetCodes = new HashSet<>();
        for (ManagedFunctionTargetSnapshot target : targets) {
            if (target == null || target.code() == null || target.code().isBlank()) {
                throw new IllegalArgumentException("managed function target code is required");
            }
            if (!targetCodes.add(target.code())) {
                throw new IllegalArgumentException(
                        "managed function duplicate target code: " + target.code());
            }
        }

        List<ManagedFunctionTargetSnapshot> candidates = targets.stream()
                .filter(target -> target.enabled() && target.weight() > 0)
                .sorted(Comparator.comparing(ManagedFunctionTargetSnapshot::code))
                .toList();
        if (candidates.isEmpty()) {
            throw new IllegalArgumentException(
                    "managed function route requires an enabled positive-weight target");
        }

        String routeConfigVersion = requireUnpaddedText(
                candidates.getFirst().routeConfigVersion(), "routeConfigVersion");
        if (candidates.stream().anyMatch(target -> !routeConfigVersion.equals(target.routeConfigVersion()))) {
            throw new IllegalArgumentException(
                    "managed function targets must share one routeConfigVersion");
        }

        long totalWeight = candidates.stream()
                .mapToLong(ManagedFunctionTargetSnapshot::weight)
                .reduce(0, Math::addExact);
        long bucket = Long.remainderUnsigned(hash(functionCode, invocationCode), totalWeight);
        int primaryIndex = primaryIndex(candidates, bucket);
        List<ManagedFunctionTargetSnapshot> ordered = new ArrayList<>(candidates.size());
        for (int offset = 0; offset < candidates.size(); offset++) {
            ordered.add(candidates.get((primaryIndex + offset) % candidates.size()));
        }
        return new ManagedFunctionRoutePlan(functionCode, invocationCode, routeConfigVersion, ordered);
    }

    private static int primaryIndex(List<ManagedFunctionTargetSnapshot> candidates, long bucket) {
        long cumulativeWeight = 0;
        for (int index = 0; index < candidates.size(); index++) {
            cumulativeWeight = Math.addExact(cumulativeWeight, candidates.get(index).weight());
            if (bucket < cumulativeWeight) {
                return index;
            }
        }
        throw new IllegalStateException("managed function routing bucket is outside configured weights");
    }

    private static long hash(String functionCode, String invocationCode) {
        byte[] digest = Sha256Digests.rawBytes((functionCode + "\n" + invocationCode).getBytes(StandardCharsets.UTF_8));
        return ByteBuffer.wrap(digest, 0, Long.BYTES).getLong();
    }

    private static String requireUnpaddedText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("managed function " + field + " is required");
        }
        if (!value.equals(value.trim())) {
            throw new IllegalArgumentException(
                    "managed function " + field + " must not have surrounding whitespace");
        }
        return value;
    }
}
