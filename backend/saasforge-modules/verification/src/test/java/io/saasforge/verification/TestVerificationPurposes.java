package io.saasforge.verification;

import io.saasforge.verification.domain.VerificationPurpose;

import static io.saasforge.verification.TestVerificationPurposes.SERVICE_REQUEST;
import static io.saasforge.verification.TestVerificationPurposes.ACTION_CONFIRM;
import static io.saasforge.verification.TestVerificationPurposes.CONTACT_VERIFY;
import static io.saasforge.verification.TestVerificationPurposes.LOGIN;
import static io.saasforge.verification.TestVerificationPurposes.ORDER_SUBMIT;
import static io.saasforge.verification.TestVerificationPurposes.EXTERNAL_ENROLLMENT;

public final class TestVerificationPurposes {

    public static final VerificationPurpose SERVICE_REQUEST = VerificationPurpose.of("SERVICE_REQUEST");
    public static final VerificationPurpose ACTION_CONFIRM = VerificationPurpose.of("ACTION_CONFIRM");
    public static final VerificationPurpose CONTACT_VERIFY = VerificationPurpose.of("CONTACT_VERIFY");
    public static final VerificationPurpose LOGIN = VerificationPurpose.of("LOGIN");
    public static final VerificationPurpose ORDER_SUBMIT = VerificationPurpose.of("ORDER_SUBMIT");
    public static final VerificationPurpose EXTERNAL_ENROLLMENT = VerificationPurpose.of("EXTERNAL_ENROLLMENT");

    private TestVerificationPurposes() {
    }
}
