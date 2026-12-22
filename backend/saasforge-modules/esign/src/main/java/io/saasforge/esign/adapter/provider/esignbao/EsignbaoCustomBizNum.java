package io.saasforge.esign.adapter.provider.esignbao;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

final class EsignbaoCustomBizNum {

    private static final String PREFIX = "lpx-esign-v1.";

    private EsignbaoCustomBizNum() {
    }

    static String format(String signerKey, String fieldKey) {
        return PREFIX + encode(signerKey) + "." + encode(fieldKey);
    }

    static String signerKey(String customBizNums) {
        if (customBizNums == null || customBizNums.isBlank()) {
            return null;
        }
        String resolvedSignerKey = null;
        for (String value : customBizNums.split(",")) {
            String candidate = value.trim();
            if (!candidate.startsWith(PREFIX)) {
                continue;
            }
            String[] encodedParts = candidate.substring(PREFIX.length()).split("\\.", -1);
            if (encodedParts.length != 2) {
                throw new IllegalArgumentException("invalid eSignBao custom business number");
            }
            String candidateSignerKey = decode(encodedParts[0]);
            String fieldKey = decode(encodedParts[1]);
            if (candidateSignerKey.isBlank() || fieldKey.isBlank()) {
                throw new IllegalArgumentException("invalid eSignBao custom business number");
            }
            if (resolvedSignerKey != null && !resolvedSignerKey.equals(candidateSignerKey)) {
                throw new IllegalArgumentException("eSignBao custom business numbers identify different signers");
            }
            resolvedSignerKey = candidateSignerKey;
        }
        return resolvedSignerKey;
    }

    private static String encode(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("custom business number component must not be blank");
        }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    private static String decode(String value) {
        return new String(Base64.getUrlDecoder().decode(value), StandardCharsets.UTF_8);
    }
}
