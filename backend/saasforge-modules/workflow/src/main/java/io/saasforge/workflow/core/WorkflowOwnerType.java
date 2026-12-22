package io.saasforge.workflow.core;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

import java.util.regex.Pattern;

/** Responsibility code interpreted by the owning application; it does not confer authority. */
public record WorkflowOwnerType(String code) {

    private static final Pattern VALID_CODE = Pattern.compile("[A-Z][A-Z0-9_]{0,29}");

    public static final WorkflowOwnerType CUSTOMER = new WorkflowOwnerType("CUSTOMER");
    public static final WorkflowOwnerType PLATFORM = new WorkflowOwnerType("PLATFORM");
    public static final WorkflowOwnerType EXTERNAL = new WorkflowOwnerType("EXTERNAL");

    public WorkflowOwnerType {
        if (code == null || !VALID_CODE.matcher(code).matches()) {
            throw new IllegalArgumentException("workflow owner code must match [A-Z][A-Z0-9_]{0,29}");
        }
    }

    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public static WorkflowOwnerType valueOf(String code) {
        return new WorkflowOwnerType(code);
    }

    @JsonValue
    public String name() {
        return code;
    }

    @Override
    public String toString() {
        return code;
    }
}
