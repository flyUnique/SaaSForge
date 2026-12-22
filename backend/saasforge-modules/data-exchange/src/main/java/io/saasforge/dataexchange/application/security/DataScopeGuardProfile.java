package io.saasforge.dataexchange.application.security;

import io.saasforge.security.DataScopeType;
import io.saasforge.security.SecurityContext;

import java.util.List;
import java.util.Map;
import java.util.Set;

public interface DataScopeGuardProfile {

    String code();

    Set<DataScopeType> supportedTypes();

    void validateRequiredContext(
            DataScopeType type,
            SecurityContext context,
            List<String> bindingIds
    );

    Map<String, Object> trustedParameters(CanonicalDataScopeSet scopes);
}
