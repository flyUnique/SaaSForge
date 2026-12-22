package io.saasforge.iam.application;

import java.util.Set;

public interface OrganizationCodeGenerator {

    String generate(String orgName, Set<String> existingCodes);
}
