package io.saasforge.contract.application;

import io.saasforge.contract.domain.ContractInstanceStatus;

public record ContractCreateResult(
        Long contractInstanceId,
        String contractNo,
        ContractInstanceStatus status,
        Long jobId
) {
}
