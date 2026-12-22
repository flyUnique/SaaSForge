package io.saasforge.fileparsing.core.transform;

import io.saasforge.fileparsing.core.stage.FileParseStageCode;

/** SaaSForge-generated publication/execution dependency, stored with the immutable stage snapshot. */
public record FileParseTransformBinding(String code, String exactVersion, String implementationDigest,
        FileParseStageCode stage, String parameterSchemaDigest, String configurationDigest, String descriptorDigest) {
    public FileParseTransformBinding {
        if (code == null || exactVersion == null || stage == null) throw new IllegalArgumentException("transform binding identity is required");
        for (String digest : new String[]{implementationDigest, parameterSchemaDigest, configurationDigest, descriptorDigest})
            if (digest == null || !digest.matches("[a-f0-9]{64}")) throw new IllegalArgumentException("transform binding requires canonical digests");
    }
}
