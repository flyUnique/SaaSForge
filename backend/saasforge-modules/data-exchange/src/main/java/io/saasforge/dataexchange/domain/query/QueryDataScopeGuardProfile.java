package io.saasforge.dataexchange.domain.query;

import java.util.Arrays;

/**
 * Closed first-phase SQL guard profiles. Runtime guard registration belongs to
 * the later data-scope guard registry; this type keeps persisted contracts
 * from naming an arbitrary profile before that registry exists.
 */
public enum QueryDataScopeGuardProfile {

    FIRST_PHASE_V1("first-phase-v1");

    private final String code;

    QueryDataScopeGuardProfile(String code) {
        this.code = code;
    }

    public String code() {
        return code;
    }

    public static boolean isRegistered(String code) {
        return Arrays.stream(values()).anyMatch(profile -> profile.code.equals(code));
    }
}
