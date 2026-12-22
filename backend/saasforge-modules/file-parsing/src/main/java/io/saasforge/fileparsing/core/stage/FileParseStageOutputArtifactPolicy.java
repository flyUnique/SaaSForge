package io.saasforge.fileparsing.core.stage;

import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public record FileParseStageOutputArtifactPolicy(
        String artifactRole,
        Set<String> allowedContentTypes,
        long maximumBytes,
        boolean required,
        int maximumSlots
) {

    private static final long PREPROCESS_MAXIMUM_BYTES = 20L * 1024L * 1024L;
    private static final long EXTRACT_MAXIMUM_BYTES = 1L * 1024L * 1024L;

    public FileParseStageOutputArtifactPolicy {
        if (artifactRole == null || artifactRole.isBlank()) {
            throw new IllegalArgumentException("artifactRole must not be blank");
        }
        allowedContentTypes = Set.copyOf(allowedContentTypes == null ? Set.of() : allowedContentTypes);
        if (allowedContentTypes.isEmpty()) {
            throw new IllegalArgumentException("allowedContentTypes must not be empty");
        }
        if (maximumBytes < 1L) {
            throw new IllegalArgumentException("maximumBytes must be positive");
        }
        if (maximumSlots < 1) {
            throw new IllegalArgumentException("maximumSlots must be positive");
        }
    }

    public static FileParseStageOutputArtifactPolicy forStage(FileParseStageCode stageCode) {
        return switch (stageCode) {
            case PREPROCESS -> new FileParseStageOutputArtifactPolicy(
                    FileParseArtifactRole.PREPROCESS_PAGE.name(), Set.of("image/png"), PREPROCESS_MAXIMUM_BYTES,
                    false, 64);
            case EXTRACT -> new FileParseStageOutputArtifactPolicy(
                    FileParseArtifactRole.EXTRACTED_JSON.name(), Set.of("application/json"), EXTRACT_MAXIMUM_BYTES,
                    true, 1);
            default -> throw new IllegalArgumentException("stage does not support remote output artifacts: "
                    + stageCode);
        };
    }

    public static List<FileParseStageOutputArtifactPolicy> forRoles(Set<FileParseArtifactRole> roles) {
        Set<FileParseArtifactRole> requiredRoles = roles == null ? Set.of() : Set.copyOf(roles);
        if (requiredRoles.isEmpty()) {
            return List.of();
        }
        return requiredRoles.stream()
                .sorted(java.util.Comparator.comparing(Enum::name))
                .map(FileParseStageOutputArtifactPolicy::forRole)
                .toList();
    }

    public static List<OutputUploadSlot> expandWithinResourceProfile(
            List<FileParseStageOutputArtifactPolicy> policies,
            FileParseResourceProfile resourceProfile
    ) {
        if (resourceProfile == null) {
            throw new IllegalArgumentException("resourceProfile must not be null");
        }
        if (policies == null || policies.isEmpty()) {
            return List.of();
        }
        List<FileParseStageOutputArtifactPolicy> orderedPolicies = policies.stream()
                .sorted(Comparator
                        .comparing(FileParseStageOutputArtifactPolicy::required).reversed()
                        .thenComparingInt(FileParseStageOutputArtifactPolicy::rolePriority)
                        .thenComparing(FileParseStageOutputArtifactPolicy::artifactRole))
                .toList();
        List<OutputUploadSlot> slots = new ArrayList<>();
        int remaining = resourceProfile.maximumArtifacts();
        for (FileParseStageOutputArtifactPolicy policy : orderedPolicies) {
            int desiredSlots = policy.slotCount(resourceProfile);
            int allocatedSlots = Math.min(desiredSlots, remaining);
            if (policy.required() && allocatedSlots < desiredSlots) {
                throw new IllegalArgumentException(
                        "resourceProfile.maximumArtifacts is smaller than required output uploads"
                );
            }
            for (int slot = 1; slot <= allocatedSlots; slot++) {
                slots.add(new OutputUploadSlot(policy, slot, allocatedSlots, slotCode(policy, slot, allocatedSlots)));
            }
            remaining -= allocatedSlots;
            if (remaining == 0) {
                break;
            }
        }
        return List.copyOf(slots);
    }

    public static FileParseStageOutputArtifactPolicy forRole(FileParseArtifactRole role) {
        if (role == null) {
            throw new IllegalArgumentException("artifact role must not be null");
        }
        return switch (role) {
            case ARCHIVE_MEMBER -> new FileParseStageOutputArtifactPolicy(
                    role.name(),
                    Set.of(
                            "application/json",
                            "application/octet-stream",
                            "application/pdf",
                            "image/jpeg",
                            "image/png",
                            "text/plain"
                    ),
                    PREPROCESS_MAXIMUM_BYTES,
                    false,
                    64
            );
            case PREPROCESS_PAGE -> new FileParseStageOutputArtifactPolicy(
                    role.name(),
                    Set.of("image/png"),
                    PREPROCESS_MAXIMUM_BYTES,
                    false,
                    64
            );
            case NATIVE_TEXT -> new FileParseStageOutputArtifactPolicy(
                    role.name(),
                    Set.of("application/json", "text/plain"),
                    EXTRACT_MAXIMUM_BYTES,
                    false,
                    1
            );
            case OCR_RAW, AI_RAW, EXTRACTED_JSON -> new FileParseStageOutputArtifactPolicy(
                    role.name(),
                    Set.of("application/json"),
                    EXTRACT_MAXIMUM_BYTES,
                    role == FileParseArtifactRole.EXTRACTED_JSON,
                    1
            );
            case EVIDENCE -> new FileParseStageOutputArtifactPolicy(
                    role.name(),
                    Set.of("application/json", "application/pdf", "image/png"),
                    PREPROCESS_MAXIMUM_BYTES,
                    false,
                    1
            );
            case INPUT -> throw new IllegalArgumentException("input artifact role is not a remote output role");
        };
    }

    public int slotCount(FileParseResourceProfile resourceProfile) {
        if (resourceProfile == null) {
            throw new IllegalArgumentException("resourceProfile must not be null");
        }
        FileParseArtifactRole role = FileParseArtifactRole.valueOf(artifactRole);
        int profileLimit = role == FileParseArtifactRole.PREPROCESS_PAGE
                ? resourceProfile.maximumPages()
                : resourceProfile.maximumArtifacts();
        return Math.min(maximumSlots, profileLimit);
    }

    private static int rolePriority(FileParseStageOutputArtifactPolicy policy) {
        FileParseArtifactRole role = FileParseArtifactRole.valueOf(policy.artifactRole);
        return switch (role) {
            case EXTRACTED_JSON -> 10;
            case PREPROCESS_PAGE -> 20;
            case NATIVE_TEXT -> 30;
            case OCR_RAW -> 40;
            case AI_RAW -> 50;
            case EVIDENCE -> 60;
            case ARCHIVE_MEMBER -> 70;
            case INPUT -> 100;
        };
    }

    private static String slotCode(FileParseStageOutputArtifactPolicy policy, int slot, int slotCount) {
        String roleCode = policy.artifactRole().toLowerCase(Locale.ROOT).replace('_', '-');
        return slotCount == 1 ? roleCode : roleCode + "-" + slot;
    }

    public record OutputUploadSlot(
            FileParseStageOutputArtifactPolicy policy,
            int slot,
            int slotCount,
            String slotCode
    ) {

        public OutputUploadSlot {
            if (policy == null) {
                throw new IllegalArgumentException("policy must not be null");
            }
            if (slot < 1) {
                throw new IllegalArgumentException("slot must be positive");
            }
            if (slotCount < slot) {
                throw new IllegalArgumentException("slotCount must be greater than or equal to slot");
            }
            if (slotCode == null || slotCode.isBlank()) {
                throw new IllegalArgumentException("slotCode must not be blank");
            }
        }
    }
}
