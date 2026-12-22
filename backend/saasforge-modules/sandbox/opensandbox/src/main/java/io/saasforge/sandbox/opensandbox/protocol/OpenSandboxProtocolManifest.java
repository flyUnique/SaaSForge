package io.saasforge.sandbox.opensandbox.protocol;

import io.saasforge.common.crypto.Sha256Digests;
import com.alibaba.opensandbox.sandbox.Sandbox;
import io.saasforge.sandbox.opensandbox.OpenSandboxProviderBindingCodec;

import java.io.IOException;
import java.io.InputStream;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public record OpenSandboxProtocolManifest(
        String sdkVersion,
        String sdkSha256,
        String serverTag,
        String serverCommit,
        String lifecycleSpecSha256,
        String execdSpecSha256,
        String execdVersion,
        String egressVersion,
        String providerProtocolVersion) {

    private static final String LIFECYCLE_RESOURCE = "opensandbox/spec/sandbox-lifecycle.yml";
    private static final String EXECD_RESOURCE = "opensandbox/spec/execd-api.yaml";

    public static OpenSandboxProtocolManifest current() {
        return new OpenSandboxProtocolManifest(
                "1.0.19",
                "708664ef6852eef4d8eb791f80dee6a8490c4980eac774e5fe2ecd500c56fae0",
                "server/v0.2.2",
                "207d94c7dc7735c143856fe5c6538b743e478786",
                "1ca5192ebb1469bdee25061df5f84003bfc547ee85194db4226072112475b450",
                "0d2f094acef7349a406b8e148b3ba3420d51f82324fb809e18a7f089eda2501e",
                "v1.0.21",
                "v1.1.4",
                OpenSandboxProviderBindingCodec.PROTOCOL_VERSION);
    }

    public List<String> classpathResourceMismatches() {
        List<String> mismatches = new ArrayList<>();
        verifyResource(LIFECYCLE_RESOURCE, lifecycleSpecSha256, mismatches);
        verifyResource(EXECD_RESOURCE, execdSpecSha256, mismatches);
        verifySdkArtifact(mismatches);
        return List.copyOf(mismatches);
    }

    public boolean execdSupportsPtyResize() {
        return resourceText(EXECD_RESOURCE).contains("/pty");
    }

    public boolean execdSupportsFileWatch() {
        String spec = resourceText(EXECD_RESOURCE);
        return spec.contains("operationId: watchFiles") || spec.contains("/files/watch");
    }

    public boolean execdSupportsPortProxy() {
        String spec = resourceText(EXECD_RESOURCE);
        return spec.contains("operationId: proxyPort") || spec.contains("/ports/");
    }

    public Map<String, String> pinnedSpecDigests() {
        return Map.of(
                "specs/sandbox-lifecycle.yml", lifecycleSpecSha256,
                "specs/execd-api.yaml", execdSpecSha256);
    }

    private void verifySdkArtifact(List<String> mismatches) {
        try {
            Path artifact = Path.of(Sandbox.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            if (!Files.isRegularFile(artifact)) {
                mismatches.add("sdk-artifact:not-a-file");
                return;
            }
            String actual = sha256(Files.readAllBytes(artifact));
            if (!sdkSha256.equals(actual)) {
                mismatches.add("sdk-artifact:" + actual);
            }
        } catch (IOException | URISyntaxException | RuntimeException exception) {
            mismatches.add("sdk-artifact:unreadable");
        }
    }

    private static void verifyResource(String name, String expected, List<String> mismatches) {
        byte[] bytes = resourceBytes(name);
        String actual = sha256(bytes);
        if (!expected.equals(actual)) {
            mismatches.add(name + ":" + actual);
        }
    }

    private static String resourceText(String name) {
        return new String(resourceBytes(name), java.nio.charset.StandardCharsets.UTF_8);
    }

    private static byte[] resourceBytes(String name) {
        try (InputStream input = OpenSandboxProtocolManifest.class.getClassLoader().getResourceAsStream(name)) {
            if (input == null) {
                throw new IllegalStateException("Missing OpenSandbox protocol resource: " + name);
            }
            return input.readAllBytes();
        } catch (IOException exception) {
            throw new IllegalStateException("Cannot read OpenSandbox protocol resource: " + name, exception);
        }
    }

    public static String sha256(byte[] bytes) {
        return Sha256Digests.bytes(bytes);
    }
}
