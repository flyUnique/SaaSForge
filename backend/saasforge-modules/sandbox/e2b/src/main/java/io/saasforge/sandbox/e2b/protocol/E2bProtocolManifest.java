package io.saasforge.sandbox.e2b.protocol;

import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public record E2bProtocolManifest(
        String e2bCommit,
        String infraCommit,
        String controlOpenApiBlob,
        String envdOpenApiBlob,
        String processProtoBlob,
        String filesystemProtoBlob,
        String protocolVersion,
        Map<String, String> classpathResources
) {

    public static final String CONTROL_OPENAPI_RESOURCE = "e2b/spec/control-openapi.yml";
    public static final String ENVD_OPENAPI_RESOURCE = "e2b/spec/envd-openapi.yml";
    public static final String PROCESS_PROTO_RESOURCE = "e2b/proto/e2b/envd/process/process.proto";
    public static final String FILESYSTEM_PROTO_RESOURCE = "e2b/proto/e2b/envd/filesystem/filesystem.proto";

    private static final E2bProtocolManifest CURRENT = new E2bProtocolManifest(
            "587c15fffb2867ff1a66e1b267834e667da304f5",
            "e19a12b8fc5d318c6e88a8edba0a94d1f153a841",
            "6ddde58ad77840174566d871b84b3230e296567a",
            "a6c0500090e9018f8125b179b6704d7b5af92f4c",
            "99376a0e378e0aa2e959dbbf00a73c36d88fadb4",
            "7c4c43174c6f75fa15773c2d7d3cacf72a307a04",
            "e2b-587c15fffb2867ff1a66e1b267834e667da304f5",
            Map.of(
                    CONTROL_OPENAPI_RESOURCE,
                    "sha256:e01b3f5506fea2a5d2d687cf8fa9ecdf19e3d04034b313cfc92e33ad2f1bd8ed",
                    ENVD_OPENAPI_RESOURCE,
                    "sha256:c71ee2ba8dcb13d39ae0e3a831a16318df076a68272e5925a71ea830a13b7d01",
                    PROCESS_PROTO_RESOURCE,
                    "sha256:96bc8ee16385d3a72233cda9d25e4846f0029d6f144c1523ba32d3ce62680ccd",
                    FILESYSTEM_PROTO_RESOURCE,
                    "sha256:dccb895f282c7e415bd78027a28e69470fb0ddd5de0677222518ddb6a9b88430"
            ));

    public E2bProtocolManifest {
        e2bCommit = requireSha(e2bCommit, "e2bCommit");
        infraCommit = requireSha(infraCommit, "infraCommit");
        controlOpenApiBlob = requireSha(controlOpenApiBlob, "controlOpenApiBlob");
        envdOpenApiBlob = requireSha(envdOpenApiBlob, "envdOpenApiBlob");
        processProtoBlob = requireSha(processProtoBlob, "processProtoBlob");
        filesystemProtoBlob = requireSha(filesystemProtoBlob, "filesystemProtoBlob");
        protocolVersion = requireText(protocolVersion, "protocolVersion");
        classpathResources = Map.copyOf(Objects.requireNonNull(
                classpathResources,
                "classpathResources must not be null"
        ));
        classpathResources.forEach((resource, digest) -> {
            requireText(resource, "classpath resource");
            requireDigest(digest, "classpath resource digest");
        });
    }

    public static E2bProtocolManifest current() {
        return CURRENT;
    }

    public boolean verifyClasspathResources() {
        return classpathResourceMismatches().isEmpty();
    }

    public Map<String, String> classpathResourceMismatches() {
        Map<String, String> mismatches = new LinkedHashMap<>();
        classpathResources.forEach((resource, expectedDigest) -> {
            String actualDigest = sha256(resource);
            if (!expectedDigest.equals(actualDigest)) {
                mismatches.put(resource, actualDigest);
            }
        });
        return Map.copyOf(mismatches);
    }

    private static String sha256(String classpathResource) {
        try (InputStream input = E2bProtocolManifest.class.getClassLoader()
                .getResourceAsStream(classpathResource)) {
            if (input == null) {
                return "missing";
            }
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) >= 0) {
                if (read > 0) {
                    digest.update(buffer, 0, read);
                }
            }
            return "sha256:" + HexFormat.of().formatHex(digest.digest());
        } catch (IOException exception) {
            throw new IllegalStateException("failed to read E2B protocol resource " + classpathResource, exception);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private static String requireSha(String value, String name) {
        String text = requireText(value, name);
        if (!text.matches("^[0-9a-f]{40}$")) {
            throw new IllegalArgumentException(name + " must be a git object sha");
        }
        return text;
    }

    private static String requireDigest(String value, String name) {
        String text = requireText(value, name);
        if (!text.matches("^sha256:[0-9a-f]{64}$")) {
            throw new IllegalArgumentException(name + " must be a sha256 digest");
        }
        return text;
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }
}
