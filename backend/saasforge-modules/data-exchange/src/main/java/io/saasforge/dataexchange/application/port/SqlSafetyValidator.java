package io.saasforge.dataexchange.application.port;

public interface SqlSafetyValidator {

    SqlValidationResult validate(SqlValidationRequest request);

    /** Public delegation requires an explicit proof that SQL does not consume a personal trusted parameter. */
    default boolean supportsIndependentShare(String sql) {
        return false;
    }
}
