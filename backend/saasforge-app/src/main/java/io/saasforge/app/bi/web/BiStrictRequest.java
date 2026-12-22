package io.saasforge.app.bi.web;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import io.saasforge.bi.application.common.BiException;

public interface BiStrictRequest {

    @JsonAnySetter
    default void rejectUnknownField(String fieldName, Object value) {
        throw BiException.invalidRequest("Unknown BI request field: " + fieldName);
    }
}
