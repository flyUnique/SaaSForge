package io.saasforge.workflow.core.template;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

import java.util.Map;

/** A known malformed stored row, distinct from repository infrastructure failures. */
public final class StoredTemplateDataException extends ApplicationException {
    private StoredTemplateDataException() {
        super(ErrorType.INTERNAL, "WORKFLOW_TEMPLATE_DATA_INVALID", "Stored workflow template data is invalid",
                Map.of(), null, false, false);
    }

    public static StoredTemplateDataException invalid() {
        return new StoredTemplateDataException();
    }
}
