package io.saasforge.fileparsing.adapter.capability;

import io.saasforge.fileparsing.port.FileParseArchiveInspector;
import io.saasforge.fileparsing.port.FileParseArchiveInspector.Inspection;
import io.saasforge.fileparsing.port.FileParseArchiveInspector.Member;
import io.saasforge.fileparsing.port.FileParseArchiveInspector.Policy;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.HashSet;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public class FileParseZipInspector implements FileParseArchiveInspector {

    @Override
    public Inspection inspect(byte[] bytes, Policy policy) {
        Objects.requireNonNull(policy, "policy must not be null");
        List<Member> members = new ArrayList<>();
        inspectArchive(requireBytes(bytes), policy, 0, members, new Totals());
        Set<String> normalizedPaths = new HashSet<>();
        for (Member member : members) {
            if (!normalizedPaths.add(member.safePath())) {
                throw rejected(
                        "FILE_PARSE_ARCHIVE_DUPLICATE_MEMBER",
                        "archive contains duplicate normalized member paths"
                );
            }
        }
        return new Inspection(members);
    }

    private static void inspectArchive(
            byte[] bytes,
            Policy policy,
            int depth,
            List<Member> members,
            Totals totals
    ) {
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.isDirectory()) {
                    zip.closeEntry();
                    continue;
                }
                String safePath = safePath(entry.getName());
                byte[] memberBytes = readMember(zip, policy, totals);
                if (isIgnoredArchiveMetadataMember(safePath)) {
                    zip.closeEntry();
                    continue;
                }
                if (++totals.memberCount > policy.maxMembers()) {
                    throw rejected("FILE_PARSE_ARCHIVE_TOO_MANY_MEMBERS", "archive member count exceeds policy");
                }
                String contentType = detectContentType(memberBytes);
                if ("application/octet-stream".equals(contentType)) {
                    String lower = safePath.toLowerCase(java.util.Locale.ROOT);
                    contentType = lower.endsWith(".json") ? "application/json" : lower.endsWith(".csv") ? "text/csv"
                            : lower.endsWith(".txt") ? "text/plain" : contentType;
                    if (FileParseNativeContent.CONTENT_TYPES.contains(contentType)) FileParseNativeContent.candidate(contentType, memberBytes);
                }
                if ("application/zip".equals(contentType) && depth + 1 > policy.maxDepth()) {
                    throw rejected(
                            "FILE_PARSE_ARCHIVE_NESTED_DEPTH_EXCEEDED",
                            "nested archive depth exceeds policy"
                    );
                }
                if (!policy.allowedContentTypes().contains(contentType)) {
                    throw rejected(
                            "FILE_PARSE_ARCHIVE_UNSUPPORTED_MEMBER_TYPE",
                            "archive member content type is not supported"
                    );
                }
                members.add(new Member(
                        safePath,
                        safeFilename(safePath),
                        contentType,
                        memberBytes.length,
                        FileParseContentDigests.sha256Hex(memberBytes),
                        memberBytes,
                        totals.memberCount - 1
                ));
                zip.closeEntry();
            }
        } catch (IOException exception) {
            throw rejected("FILE_PARSE_ARCHIVE_DAMAGED", "archive cannot be read", exception);
        }
    }

    private static byte[] readMember(ZipInputStream zip, Policy policy, Totals totals) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        long memberBytes = 0;
        int read;
        while ((read = zip.read(buffer)) != -1) {
            memberBytes += read;
            if (memberBytes > policy.maxMemberBytes()) {
                throw rejected("FILE_PARSE_ARCHIVE_MEMBER_TOO_LARGE", "archive member exceeds policy");
            }
            totals.totalBytes += read;
            if (totals.totalBytes > policy.maxTotalBytes()) {
                throw rejected("FILE_PARSE_ARCHIVE_TOTAL_SIZE_EXCEEDED", "archive total expanded size exceeds policy");
            }
            output.write(buffer, 0, read);
        }
        return output.toByteArray();
    }

    static String detectContentType(byte[] bytes) {
        byte[] value = requireBytes(bytes);
        if (hasPrefix(value, new byte[]{'P', 'K', 0x03, 0x04})
                || hasPrefix(value, new byte[]{'P', 'K', 0x05, 0x06})
                || hasPrefix(value, new byte[]{'P', 'K', 0x07, 0x08})) {
            return "application/zip";
        }
        if (value.length >= 5
                && value[0] == '%'
                && value[1] == 'P'
                && value[2] == 'D'
                && value[3] == 'F'
                && value[4] == '-') {
            return "application/pdf";
        }
        if (value.length >= 8
                && (value[0] & 0xFF) == 0x89
                && value[1] == 0x50
                && value[2] == 0x4E
                && value[3] == 0x47
                && value[4] == 0x0D
                && value[5] == 0x0A
                && value[6] == 0x1A
                && value[7] == 0x0A) {
            return "image/png";
        }
        if (value.length >= 3
                && (value[0] & 0xFF) == 0xFF
                && (value[1] & 0xFF) == 0xD8
                && (value[2] & 0xFF) == 0xFF) {
            return "image/jpeg";
        }
        if (value.length >= 12
                && value[0] == 'R'
                && value[1] == 'I'
                && value[2] == 'F'
                && value[3] == 'F'
                && value[8] == 'W'
                && value[9] == 'E'
                && value[10] == 'B'
                && value[11] == 'P') {
            return "image/webp";
        }
        return "application/octet-stream";
    }

    private static boolean hasPrefix(byte[] value, byte[] prefix) {
        return value.length >= prefix.length
                && Arrays.equals(Arrays.copyOf(value, prefix.length), prefix);
    }

    private static String safePath(String name) {
        if (name == null || name.isBlank() || name.indexOf('\0') >= 0) {
            throw rejected("FILE_PARSE_ARCHIVE_UNSAFE_PATH", "archive member path is unsafe");
        }
        String normalized = name.replace('\\', '/');
        if (normalized.startsWith("/")
                || normalized.startsWith("~")
                || normalized.contains("//")
                || normalized.matches("(?i)^[a-z]:/.*")) {
            throw rejected("FILE_PARSE_ARCHIVE_UNSAFE_PATH", "archive member path is unsafe");
        }
        for (String part : normalized.split("/")) {
            if (part.isBlank() || ".".equals(part) || "..".equals(part)) {
                throw rejected("FILE_PARSE_ARCHIVE_UNSAFE_PATH", "archive member path is unsafe");
            }
        }
        return normalized;
    }

    private static boolean isIgnoredArchiveMetadataMember(String safePath) {
        String normalized = safePath.replace('\\', '/');
        if (normalized.startsWith("__MACOSX/")) {
            return true;
        }
        String filename = safeFilename(normalized);
        return ".DS_Store".equals(filename)
                || "Thumbs.db".equalsIgnoreCase(filename)
                || "desktop.ini".equalsIgnoreCase(filename)
                || filename.startsWith("._");
    }

    private static String safeFilename(String safePath) {
        int lastSlash = safePath.lastIndexOf('/');
        return lastSlash < 0 ? safePath : safePath.substring(lastSlash + 1);
    }

    private static byte[] requireBytes(byte[] bytes) {
        if (bytes == null) {
            throw new IllegalArgumentException("bytes must not be null");
        }
        return bytes;
    }

    private static FileParseInputRejectedException rejected(String code, String message) {
        return new FileParseInputRejectedException(code, message);
    }

    private static FileParseInputRejectedException rejected(String code, String message, Throwable cause) {
        return new FileParseInputRejectedException(code, message, cause);
    }

    private static final class Totals {
        private int memberCount;
        private long totalBytes;
    }

}
