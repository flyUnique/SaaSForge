package io.saasforge.app.web.support;

import com.fasterxml.jackson.annotation.JsonAnySetter;

/** Current metadata requests reject unknown properties, including former root scope aliases. */
public interface MetadataScopeBodyContract {

    @JsonAnySetter
    default void rejectUnknownProperty(String name, Object value) {
        throw new IllegalArgumentException("Unknown metadata request property: " + name);
    }
}
