package io.saasforge.iam.application;

import io.saasforge.common.text.PinyinCodeGenerator;

import java.util.Objects;
import java.util.Set;

public final class PinyinOrganizationCodeGenerator implements OrganizationCodeGenerator {

    @Override
    public String generate(String orgName, Set<String> existingCodes) {
        Objects.requireNonNull(orgName, "orgName must not be null");
        return PinyinCodeGenerator.generateUnique(orgName, existingCodes, "organization name must produce a code");
    }
}
