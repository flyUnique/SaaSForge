package io.saasforge.app.web.support;

import com.fasterxml.jackson.annotation.JsonAnySetter;

/** Exact public command shape; server-owned actor/execution fields cannot be supplied by clients. */
public interface StrictRequestBodyContract {
    @JsonAnySetter
    default void rejectUnknownProperty(String name,Object value) {
        throw new IllegalArgumentException("REQUEST_BODY_UNKNOWN_FIELD");
    }
}
