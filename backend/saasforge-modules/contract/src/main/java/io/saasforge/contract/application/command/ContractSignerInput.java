package io.saasforge.contract.application.command;

import io.saasforge.esign.domain.EsignSignerType;

import java.util.Objects;

public record ContractSignerInput(
        String signerKey,
        EsignSignerType signerType,
        String name,
        String mobile,
        String email,
        String organizationName,
        String organizationRegistrationNo,
        String legalRepresentativeName,
        String operatorName,
        String refType,
        String refId
) {
    public ContractSignerInput {
        signerKey = requireText(signerKey, "signerKey");
        signerType = Objects.requireNonNull(signerType, "signerType must not be null");
        name = optionalText(name);
        mobile = optionalText(mobile);
        email = optionalText(email);
        organizationName = optionalText(organizationName);
        organizationRegistrationNo = optionalText(organizationRegistrationNo);
        legalRepresentativeName = optionalText(legalRepresentativeName);
        operatorName = optionalText(operatorName);
        refType = optionalText(refType);
        refId = optionalText(refId);
        if (name == null && organizationName == null) {
            throw new IllegalArgumentException("signer name or organizationName is required");
        }
    }

    public static ContractSignerInput person(
            String signerKey,
            String name,
            String mobile,
            String email,
            String refType,
            String refId
    ) {
        return new ContractSignerInput(
                signerKey,
                EsignSignerType.PERSON,
                name,
                mobile,
                email,
                null,
                null,
                null,
                null,
                refType,
                refId
        );
    }

    public static ContractSignerInput organization(
            String signerKey,
            String organizationName,
            String organizationRegistrationNo,
            String legalRepresentativeName,
            String operatorName,
            String mobile,
            String email,
            String refType,
            String refId
    ) {
        return new ContractSignerInput(
                signerKey,
                EsignSignerType.ORGANIZATION,
                operatorName,
                mobile,
                email,
                organizationName,
                organizationRegistrationNo,
                legalRepresentativeName,
                operatorName,
                refType,
                refId
        );
    }

    private static String requireText(String value, String field) {
        String text = optionalText(value);
        if (text == null) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return text;
    }

    private static String optionalText(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
