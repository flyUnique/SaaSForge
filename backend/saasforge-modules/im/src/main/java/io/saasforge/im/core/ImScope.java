package io.saasforge.im.core;


public record ImScope(Long tenantId, Long sourceAppId) {
    public ImScope { ImRules.id(tenantId); ImRules.id(sourceAppId); }
}
