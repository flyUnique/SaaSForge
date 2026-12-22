package io.saasforge.fileparsing.adapter.capability;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

final class FileParseContentDigests {

    private FileParseContentDigests() {
    }

    static String sha256Hex(byte[] bytes) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder builder = new StringBuilder(digest.length * 2);
            for (byte value : digest) {
                builder.append(String.format("%02x", value));
            }
            return builder.toString();
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }
}
