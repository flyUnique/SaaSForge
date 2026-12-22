package io.saasforge.contract.domain;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

final class ContractEventSupport {

    private ContractEventSupport() {
    }

    static Map<String, Object> payload(ContractInstance instance) {
        Objects.requireNonNull(instance, "instance must not be null");
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("tenantId", instance.tenantId());
        payload.put("sourceAppId", instance.sourceAppId());
        payload.put("contractInstanceId", instance.id());
        payload.put("contractNo", instance.contractNo());
        payload.put("bizType", instance.bizType());
        payload.put("bizId", instance.bizId());
        return payload;
    }

    static void put(Map<String, Object> payload, String key, Object value) {
        if (value != null && (!(value instanceof String text) || !text.isBlank())) {
            payload.put(key, value);
        }
    }
}
