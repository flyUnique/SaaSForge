package io.saasforge.fileparsing.core.workspace;

public final class FileParseWorkspaceActorValidator {

    private FileParseWorkspaceActorValidator() {
    }

    public static void requireTrustedActor(String actorType, Long actorId, String executionReference) {
        if (actorType == null || actorType.isBlank() || !actorType.equals(actorType.trim())) {
            throw new IllegalArgumentException("actorType must not be blank");
        }
        switch (actorType) {
            case "SYSTEM" -> {
                if (actorId != null) {
                    throw new IllegalArgumentException("SYSTEM actorId must be null");
                }
                requireExecutionReference(executionReference);
            }
            case "SYS_USER", "CUSTOMER" -> {
                if (actorId == null || actorId < 1) {
                    throw new IllegalArgumentException(actorType + " actorId must be positive");
                }
                if (executionReference != null && (executionReference.isBlank()
                        || !executionReference.equals(executionReference.trim()))) {
                    throw new IllegalArgumentException("executionReference must not be blank when present");
                }
            }
            default -> throw new IllegalArgumentException("actorType must be SYSTEM, SYS_USER, or CUSTOMER");
        }
    }

    private static void requireExecutionReference(String executionReference) {
        if (executionReference == null || executionReference.isBlank()
                || !executionReference.equals(executionReference.trim())) {
            throw new IllegalArgumentException("executionReference must not be blank for SYSTEM");
        }
    }
}
