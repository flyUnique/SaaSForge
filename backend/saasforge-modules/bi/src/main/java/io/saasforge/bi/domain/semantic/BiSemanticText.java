package io.saasforge.bi.domain.semantic;

import io.saasforge.bi.domain.version.BiContractSupport;

public final class BiSemanticText {

    private static final int MAX_CODE_LENGTH = 64;
    private static final int MAX_NAME_LENGTH = 120;
    private static final int MAX_DESCRIPTION_LENGTH = 500;

    private BiSemanticText() {
    }

    public static String requireCode(String value) {
        BiContractSupport.requireCode(value, "code");
        if (value.length() > MAX_CODE_LENGTH) {
            throw new IllegalArgumentException("code exceeds 64 characters");
        }
        return value;
    }

    public static String requireName(String value) {
        BiContractSupport.requireText(value, "name");
        if (value.length() > MAX_NAME_LENGTH) {
            throw new IllegalArgumentException("name exceeds 120 characters");
        }
        return value;
    }

    public static String requireDescription(String value) {
        if (value != null && value.length() > MAX_DESCRIPTION_LENGTH) {
            throw new IllegalArgumentException("description exceeds 500 characters");
        }
        return value;
    }
}
