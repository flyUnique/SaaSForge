package io.saasforge.metadatarelease.port;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

/** Versioned receiver wire contract. Version 2 mutating paths are never sent to a legacy receiver. */
public final class ReleaseReceiverProtocol {
    public static final String VERSION = "2.1";
    public static final String VERSION_HEADER = "X-Metadata-Release-Protocol";
    public static final String ENVIRONMENT_HEADER = "X-Metadata-Release-Environment";
    public static final String APP_HEADER = "X-Metadata-Release-App";

    private static final int MAX_DESTINATION_CODE_POINTS = 128;

    private ReleaseReceiverProtocol() { }

    public static String destinationHeader(String value) {
        if (value == null || value.isEmpty() || value.codePointCount(0, value.length()) > MAX_DESTINATION_CODE_POINTS) {
            throw new IllegalArgumentException("METADATA_RELEASE_RECEIVER_DESTINATION_INVALID");
        }
        try {
            var encoded = StandardCharsets.UTF_8.newEncoder().encode(CharBuffer.wrap(value));
            byte[] utf8 = new byte[encoded.remaining()];
            encoded.get(utf8);
            return Base64.getUrlEncoder().withoutPadding().encodeToString(utf8);
        } catch (CharacterCodingException invalid) {
            throw new IllegalArgumentException("METADATA_RELEASE_RECEIVER_DESTINATION_INVALID");
        }
    }

    public static void requireDestination(String version, String expectedEnvironment, String expectedApp,
            String environment, String app) {
        if (!VERSION.equals(version)) {
            throw new ApplicationException(ErrorType.CONFLICT, "METADATA_RELEASE_RECEIVER_PROTOCOL_UNSUPPORTED",
                    "接收端要求发布协议 2.1");
        }
        // Compare to the unique canonical encoding. No attacker-controlled decoding or normalization.
        if (!destinationHeader(environment).equals(expectedEnvironment) || !destinationHeader(app).equals(expectedApp)) {
            throw new ApplicationException(ErrorType.CONFLICT, "METADATA_RELEASE_RECEIVER_DESTINATION_MISMATCH",
                    "接收端环境或 App 与发布目标不一致");
        }
    }
}
