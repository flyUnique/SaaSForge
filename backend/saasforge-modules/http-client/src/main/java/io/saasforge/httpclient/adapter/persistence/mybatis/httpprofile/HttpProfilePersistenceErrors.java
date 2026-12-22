package io.saasforge.httpclient.adapter.persistence.mybatis.httpprofile;

import io.saasforge.common.persistence.SqlConstraintViolations;

final class HttpProfilePersistenceErrors {
    private HttpProfilePersistenceErrors() { }

    static boolean isCodeConflict(Throwable failure) {
        return SqlConstraintViolations.isUniqueConstraint(failure, "uk_http_profile_app_tenant_code");
    }
}
