package io.saasforge.ocr.adapter.provider.huawei;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.ocr.port.OcrNativeCredentials.BindingIdentity;
import io.saasforge.ocr.port.OcrNativeCredentials.Target;

import java.net.URI;
import java.time.Duration;
import java.util.Objects;

/** Shared identity calculation for runtime bindings and the verified predecessor import. */
public final class HuaweiOcrBindingDigests {
    private HuaweiOcrBindingDigests() { }

    public static String legacy(URI endpoint, String projectId, String accessKey, String secretKey, String sessionToken,
            HuaweiOcrProvider.TextOperation operation, boolean orientation, boolean eraseSeal, Duration timeout) {
        return Sha256Digests.framed(endpoint.toASCIIString(), projectId, accessKey, secretKey, Objects.toString(sessionToken, ""),
                operation.name(), Boolean.toString(orientation), Boolean.toString(eraseSeal), timeout.toString());
    }

    public static String managed(Target target, BindingIdentity binding, HuaweiOcrProvider.TextOperation operation,
            boolean orientation, boolean eraseSeal, Duration timeout) {
        return Sha256Digests.framed("huawei-managed-ocr-v1", target.origin().toASCIIString(), target.region(), target.projectId(),
                Long.toString(binding.registrationId()), Long.toString(binding.revision()), Long.toString(binding.bindingId()),
                Long.toString(binding.bindingGeneration()), operation.name(), Boolean.toString(orientation), Boolean.toString(eraseSeal),
                timeout.toString());
    }
}
