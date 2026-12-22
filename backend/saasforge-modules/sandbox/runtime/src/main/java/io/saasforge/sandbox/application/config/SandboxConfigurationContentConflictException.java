package io.saasforge.sandbox.application.config;

public final class SandboxConfigurationContentConflictException extends RuntimeException {

    public SandboxConfigurationContentConflictException(String resourceType, String code, int version) {
        super(resourceType + " " + code + " version " + version
                + " 已发布；同一版本只能切换启用状态，修改内容必须创建新版本");
    }
}
