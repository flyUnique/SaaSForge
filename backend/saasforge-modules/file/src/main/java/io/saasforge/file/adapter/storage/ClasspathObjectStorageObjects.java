package io.saasforge.file.adapter.storage;

import io.saasforge.file.port.GetObjectResponse;
import io.saasforge.file.port.ObjectMetadata;

import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

public final class ClasspathObjectStorageObjects {

    private static final String PREFIX = "classpath:";
    private static final String ALLOWED_RESOURCE_PREFIX = "static/brand/";

    private ClasspathObjectStorageObjects() {
    }

    public static boolean supports(String objectKey) {
        return objectKey != null && objectKey.startsWith(PREFIX);
    }

    public static GetObjectResponse getObject(String objectKey) {
        byte[] content = read(objectKey);
        return new GetObjectResponse(
                objectKey,
                contentType(objectKey),
                (long) content.length,
                sha256(content),
                content
        );
    }

    public static ObjectMetadata getObjectMetadata(String objectKey) {
        byte[] content = read(objectKey);
        return new ObjectMetadata(
                objectKey,
                contentType(objectKey),
                (long) content.length,
                sha256(content)
        );
    }

    private static byte[] read(String objectKey) {
        String resourcePath = objectKey.substring(PREFIX.length());
        if (resourcePath.startsWith("/")) {
            resourcePath = resourcePath.substring(1);
        }
        if (!resourcePath.startsWith(ALLOWED_RESOURCE_PREFIX)) {
            throw new IllegalArgumentException("classpath object path is not allowed: " + objectKey);
        }
        try (InputStream stream = Thread.currentThread()
                .getContextClassLoader()
                .getResourceAsStream(resourcePath)) {
            if (stream == null) {
                throw new IllegalArgumentException("classpath object not found: " + objectKey);
            }
            return stream.readAllBytes();
        } catch (IOException exception) {
            throw new IllegalStateException("failed to read classpath object: " + objectKey, exception);
        }
    }

    private static String contentType(String objectKey) {
        String lower = objectKey.toLowerCase();
        if (lower.endsWith(".png")) {
            return "image/png";
        }
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) {
            return "image/jpeg";
        }
        if (lower.endsWith(".gif")) {
            return "image/gif";
        }
        if (lower.endsWith(".webp")) {
            return "image/webp";
        }
        return "application/octet-stream";
    }

    private static String sha256(byte[] content) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(content));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 digest is not available", exception);
        }
    }
}
