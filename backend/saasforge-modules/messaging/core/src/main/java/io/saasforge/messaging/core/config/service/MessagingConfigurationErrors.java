package io.saasforge.messaging.core.config.service;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

public final class MessagingConfigurationErrors {
    private MessagingConfigurationErrors() { }
    public static ApplicationException notFound() { return error(ErrorType.NOT_FOUND, "MESSAGING_CONFIGURATION_NOT_FOUND"); }
    public static ApplicationException conflict() { return error(ErrorType.CONFLICT, "MESSAGING_CONFIGURATION_CONFLICT"); }
    public static ApplicationException forbidden() { return error(ErrorType.FORBIDDEN, "MESSAGING_CONFIGURATION_FORBIDDEN"); }
    public static ApplicationException unavailable() { return error(ErrorType.BUSINESS, "MESSAGING_CONFIGURATION_UNAVAILABLE"); }
    private static ApplicationException error(ErrorType type, String code) { return new ApplicationException(type, code, code); }
}
