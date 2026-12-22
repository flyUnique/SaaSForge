package io.saasforge.ocr.port;

import java.util.Map;
import java.util.Objects;

/** Provider-owned immutable native metadata. Configuration is one-way fingerprinted; dependency classes are hashed by the host. */
public record OcrNativeProviderBinding(String schemaVersion,String providerCode,String configurationDigest,Map<String,Class<?>> implementationDependencies) {
    public static final String VERSION="ocr-provider-native-binding/v1";
    public OcrNativeProviderBinding {
        if(!VERSION.equals(schemaVersion) || providerCode==null || !providerCode.matches("[a-z0-9][a-z0-9._-]{0,39}")
                || configurationDigest==null || !configurationDigest.matches("[a-f0-9]{64}"))throw new IllegalArgumentException("invalid native OCR provider binding");
        implementationDependencies=Map.copyOf(Objects.requireNonNull(implementationDependencies));
        if(implementationDependencies.isEmpty() || implementationDependencies.size()>32
                || implementationDependencies.keySet().stream().anyMatch(key->!key.matches("[a-z][a-z0-9._-]{0,63}")))throw new IllegalArgumentException("native OCR implementation closure required");
    }
}
