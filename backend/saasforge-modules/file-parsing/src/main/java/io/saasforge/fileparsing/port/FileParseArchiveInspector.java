package io.saasforge.fileparsing.port;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

public interface FileParseArchiveInspector {

    Inspection inspect(byte[] bytes, Policy policy);

    record Policy(
            int maxMembers,
            long maxMemberBytes,
            long maxTotalBytes,
            int maxDepth,
            Set<String> allowedContentTypes
    ) {

        public Policy {
            if (maxMembers < 1 || maxMemberBytes < 1 || maxTotalBytes < 1 || maxDepth < 0) {
                throw new IllegalArgumentException("archive policy limits must be valid");
            }
            allowedContentTypes = Set.copyOf(Objects.requireNonNull(
                    allowedContentTypes,
                    "allowedContentTypes must not be null"
            ).stream().map(FileParseArchiveInspector::canonicalContentType).toList());
            if (allowedContentTypes.isEmpty()) {
                throw new IllegalArgumentException("allowedContentTypes must not be empty");
            }
        }
    }

    record Inspection(List<Member> members) {

        public Inspection {
            members = List.copyOf(Objects.requireNonNull(members, "members must not be null"));
        }
    }

    record Member(
            String safePath,
            String safeFilename,
            String contentType,
            long sizeBytes,
            String checksumSha256,
            byte[] bytes,
            int memberOrder
    ) {

        public Member {
            safePath = requireText(safePath, "safePath");
            safeFilename = requireText(safeFilename, "safeFilename");
            contentType = canonicalContentType(contentType);
            checksumSha256 = requireText(checksumSha256, "checksumSha256");
            if (sizeBytes < 0 || memberOrder < 0) {
                throw new IllegalArgumentException("member size and order must not be negative");
            }
            bytes = Arrays.copyOf(Objects.requireNonNull(bytes, "bytes must not be null"), bytes.length);
        }

        @Override
        public byte[] bytes() {
            return Arrays.copyOf(bytes, bytes.length);
        }
    }

    private static String canonicalContentType(String value) {
        return requireText(value, "contentType").split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank() || !value.equals(value.trim())) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }
}
