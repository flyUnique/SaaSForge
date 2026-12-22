package io.saasforge.externalautomation.application;

import java.util.Optional;

public interface ExternalOperationRegistry {
    Optional<ExternalOperationDefinition> find(String siteCode, String operationCode, String operationVersion);
}
