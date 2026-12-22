package io.saasforge.fileparsing.adapter.capability;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

public class FileParseInputRejectedException extends ApplicationException {

    private final String issueCode;
    private final String safeMessage;

    public FileParseInputRejectedException(String issueCode, String safeMessage) {
        this(issueCode, safeMessage, null);
    }

    public FileParseInputRejectedException(String issueCode, String safeMessage, Throwable cause) {
        super(
                ErrorType.BAD_REQUEST,
                requireText(issueCode, "issueCode"),
                requireText(issueCode, "issueCode") + ": " + requireText(safeMessage, "safeMessage"),
                cause
        );
        this.issueCode = requireText(issueCode, "issueCode");
        this.safeMessage = requireText(safeMessage, "safeMessage");
    }

    public String issueCode() {
        return issueCode;
    }

    public String safeMessage() {
        return safeMessage;
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank() || !value.equals(value.trim())) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }
}
