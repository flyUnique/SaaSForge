package io.saasforge.expression.model;

import io.saasforge.expression.application.ExpressionDigestService;

import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/** Logical component identities and content hashes; never deployment addresses. */
public record ExpressionImplementationManifest(Map<String, String> codeArtifacts,
        Map<String, String> algorithmDependencies, Map<String, String> configuration) {
    public ExpressionImplementationManifest {
        codeArtifacts = freeze(codeArtifacts);
        algorithmDependencies = freeze(algorithmDependencies);
        configuration = freeze(configuration);
        if (codeArtifacts.isEmpty()) {
            throw new IllegalArgumentException("implementation code artifacts are required");
        }
    }

    public String digest() {
        return new ExpressionDigestService().sha256(Map.of("code", codeArtifacts,
                "dependencies", algorithmDependencies, "configuration", configuration));
    }

    private static Map<String, String> freeze(Map<String, String> values) {
        Objects.requireNonNull(values);
        if (values.size() > 256) {
            throw new IllegalArgumentException("implementation manifest is too large");
        }
        var result = new TreeMap<String, String>();
        values.forEach((name, digest) -> {
            if (name == null || !name.matches("[a-z][a-z0-9._-]{0,127}")
                    || digest == null || !digest.matches("sha256:[0-9a-f]{64}")) {
                throw new IllegalArgumentException("manifest requires logical names and SHA-256 hashes");
            }
            result.put(name, digest);
        });
        return Collections.unmodifiableMap(result);
    }
}
