package io.saasforge.metadatarelease.core;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

public final class ReleaseTargetIdentityConflictException extends ApplicationException {

    private ReleaseTargetIdentityConflictException(String code, String message) {
        super(ErrorType.CONFLICT, code, message);
    }

    public static ReleaseTargetIdentityConflictException environmentMismatch() {
        return new ReleaseTargetIdentityConflictException(
                "METADATA_RELEASE_TARGET_ENVIRONMENT_MISMATCH",
                "目标服务环境与登记记录不一致，请检查目标地址");
    }

    public static ReleaseTargetIdentityConflictException appMismatch() {
        return new ReleaseTargetIdentityConflictException(
                "METADATA_RELEASE_TARGET_APP_MISMATCH",
                "目标服务 App 与登记记录不一致，请检查目标地址");
    }
}
