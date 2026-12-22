package io.saasforge.externalautomation.core;

/** Business ownership is independent from the actor executing an account operation. */
public record ExternalAccountOwner(String ownerType, Long ownerId) {
    public ExternalAccountOwner {
        if (ownerType == null || ownerType.isBlank()) {
            throw new IllegalArgumentException("ownerType must not be blank");
        }
        if (ownerId == null || ownerId <= 0) {
            throw new IllegalArgumentException("ownerId must be positive");
        }
    }
}
