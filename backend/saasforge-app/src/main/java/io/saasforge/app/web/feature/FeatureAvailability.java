package io.saasforge.app.web.feature;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import org.springframework.beans.factory.ObjectProvider;

public final class FeatureAvailability {

    private FeatureAvailability() {
    }

    public static <T> T require(ObjectProvider<T> provider, String errorCode, String message) {
        T service = provider.getIfAvailable();
        if (service == null) {
            throw new ApplicationException(ErrorType.BUSINESS, errorCode, message);
        }
        return service;
    }
}
