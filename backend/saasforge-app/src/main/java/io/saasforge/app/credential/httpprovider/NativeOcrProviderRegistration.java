package io.saasforge.app.credential.httpprovider;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerPolicy;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialTarget;
import io.saasforge.ocr.port.OcrNativeCredentials.Target;

import java.util.List;

public record NativeOcrProviderRegistration(CredentialScope scope, Target target) {
    public static final String TYPE = "OCR_NATIVE_PROVIDER";
    public static final String PURPOSE = "OCR_NATIVE_RECOGNIZE";
    public static final String STAGE = "20261111042553";
    public static final String SIGNED_BATCH = "OCR_SIGNED_PROVIDER";
    public static final String SIGNED_STAGE = "20261111055003";
    public static final long LEGACY_VOLCENGINE_ID = 49041003L;
    public static final long LEGACY_HUAWEI_ID = 49041004L;
    public static final long LEGACY_ALIYUN_ID = 49041001L;
    public static final long LEGACY_TENCENT_ID = 49041002L;

    public NativeOcrProviderRegistration {
        java.util.Objects.requireNonNull(scope);
        java.util.Objects.requireNonNull(target.selection());
    }

    public CredentialConsumerRef consumer() { return new CredentialConsumerRef(TYPE, target.selection().id()); }

    public CredentialAuthenticationScheme scheme() {
        return switch (target.vendor()) {
            case ALIYUN -> CredentialAuthenticationScheme.ALIYUN_ACCESS_KEY;
            case TENCENT -> CredentialAuthenticationScheme.TENCENT_ACCESS_KEY;
            case VOLCENGINE -> CredentialAuthenticationScheme.VOLCENGINE_ACCESS_KEY;
            case HUAWEI -> CredentialAuthenticationScheme.HUAWEI_ACCESS_KEY;
        };
    }

    public String protocolVersion() {
        return switch (target.vendor()) {
            case ALIYUN -> "2021-07-07";
            case TENCENT -> "2018-11-19";
            case VOLCENGINE -> "2020-08-26";
            case HUAWEI -> "v2";
        };
    }

    public CredentialConsumerPolicy policy() {
        var nativeTarget = CredentialTarget.nativeProvider(scheme(), "OCR_NATIVE", protocolVersion(), List.of(target.origin()));
        if (target.vendor() == io.saasforge.credential.core.model.CredentialMaterial.CloudVendor.HUAWEI
                || target.vendor() == io.saasforge.credential.core.model.CredentialMaterial.CloudVendor.VOLCENGINE) {
            return new CredentialConsumerPolicy(nativeTarget, target.selection().revision(),
                    Sha256Digests.framed("ocr-native-signed-v1", target.vendor().name(), target.origin().toString(),
                            target.region(), protocolVersion(), java.util.Objects.toString(target.projectId(), ""),
                            java.util.Objects.toString(target.optionsDigest(), "")));
        }
        return new CredentialConsumerPolicy(nativeTarget, target.selection().revision(),
                Sha256Digests.framed("ocr-native-sdk-v1", target.vendor().name(), target.origin().toString(), target.region(), protocolVersion()));
    }

    public boolean matches(CredentialBinding binding) {
        return binding != null && binding.status() == CredentialBinding.Status.ACTIVE && scope.equals(binding.scope())
                && scope.equals(binding.consumerScope()) && consumer().equals(binding.consumer()) && PURPOSE.equals(binding.purpose())
                && scheme() == binding.scheme() && policy().equals(binding.consumerPolicy()) && binding.fixedMaterialVersion() != null;
    }
}
