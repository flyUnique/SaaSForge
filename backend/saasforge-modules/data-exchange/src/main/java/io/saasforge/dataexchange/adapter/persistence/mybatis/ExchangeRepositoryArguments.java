package io.saasforge.dataexchange.adapter.persistence.mybatis;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadata.installation.NativeMetadataOwner;

import java.util.Objects;

final class ExchangeRepositoryArguments {

    private ExchangeRepositoryArguments() {
    }

    static Long requirePositive(Long value, String name) {
        Objects.requireNonNull(value, name);
        if (value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }

    static NativeMetadataOwner requireOwner(NativeMetadataOwner owner) {
        Objects.requireNonNull(owner, "owner");
        if (owner.scope().equals(MetadataScope.GLOBAL)) throw new IllegalArgumentException("Data Exchange has no GLOBAL owner");
        requireAppId(owner.appId());
        return owner;
    }

    static Long requireAppId(Long value) {
        return requirePositive(value, "appId");
    }

    static Long optionalPositive(Long value, String name) {
        if (value != null && value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }

    static String requireCode(String value, String name) {
        Objects.requireNonNull(value, name);
        if (value.isBlank() || !value.equals(value.trim())) {
            throw new IllegalArgumentException(name + " must be non-blank and trimmed");
        }
        return value;
    }
}
