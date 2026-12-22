package io.saasforge.iam.port.directory;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

public final class DirectoryIntegrationException extends ApplicationException {
    public DirectoryIntegrationException(String code) {
        super(ErrorType.BUSINESS, code, "Directory request failed; review the source configuration or retry");
    }
}
