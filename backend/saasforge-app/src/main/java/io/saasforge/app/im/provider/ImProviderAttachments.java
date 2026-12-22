package io.saasforge.app.im.provider;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.file.application.DirectFileUploadCommand;
import io.saasforge.file.application.FileAccessAction;
import io.saasforge.file.application.FileAccessDeniedException;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.FileContentTypeSupport;
import io.saasforge.file.application.FileNotFoundException;
import io.saasforge.file.application.FileValidationException;
import io.saasforge.file.application.ReadFileContentForAccessCommand;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.im.core.ImContent;
import io.saasforge.im.core.ImException;
import io.saasforge.im.core.ImMessageKind;
import io.saasforge.security.SecurityContext;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;
import java.util.Set;

import static io.saasforge.app.im.provider.ImProviderAdapter.Attachment;
import static io.saasforge.app.im.provider.ImProviderAdapter.AttachmentData;
import static io.saasforge.app.im.provider.ImProviderAdapter.InvalidAttachment;

/** Mediates the provider's binary transport and the scoped File asset lifecycle. */
public final class ImProviderAttachments {
    public static final int MAX_FILE_BYTES = 8 * 1024 * 1024;
    public static final int MAX_BATCH_BYTES = 16 * 1024 * 1024;
    public static final int MAX_FILES = 4;
    public static final String BIZ_TYPE = "IM_PROVIDER_ATTACHMENT";
    private static final String ROLE = "IM_ATTACHMENT";
    private static final String OCTETS = FileContentTypeSupport.OCTET_STREAM;
    private final FileApplicationService files;
    private final Set<String> allowedTypes;

    ImProviderAttachments(FileApplicationService files, Set<String> allowedTypes) {
        this.files = files;
        this.allowedTypes = Set.copyOf(allowedTypes);
    }

    ImContent materialize(SecurityContext identity, Long conversationId, String messageKey, ImProviderAdapter adapter,
            ImProviderAdapter.Config config, ImProviderAdapter.Inbound event, ImProviderAdapter.Transport transport,
            Runnable requireAdoption) {
        var parts = new ArrayList<ImContent.Part>();
        if (!event.text().isBlank()) {
            parts.add(ImContent.text(event.text()).parts().getFirst());
        }
        try {
            validate(event.attachments());
            int remaining = MAX_BATCH_BYTES;
            var downloads = new ArrayList<AttachmentData>();
            for (var attachment : event.attachments()) {
                var data = adapter.download(config, attachment, Math.min(MAX_FILE_BYTES, remaining), transport);
                if (data.size() == 0 || data.size() > remaining || data.size() > MAX_FILE_BYTES
                        || (attachment.size() > 0 && attachment.size() != data.size())) {
                    throw new InvalidAttachment();
                }
                remaining -= data.size();
                byte[] bytes = data.bytes();
                downloads.add(new AttachmentData(filename(data.filename(), attachment.image() ? "image" : "file"),
                        contentType(bytes, data.mime(), attachment.mime(), attachment.image(), allowedTypes), bytes));
            }
            for (int index = 0; index < downloads.size(); index++) {
                requireAdoption.run();
                var data = downloads.get(index);
                byte[] bytes = data.bytes();
                String hash = Sha256Digests.bytes(bytes);
                String binding = conversationId.toString();
                String uploadKey = "im-provider:" + Sha256Digests.framed(identity.appId().toString(), binding,
                        messageKey, Integer.toString(index));
                var asset = files.directUpload(new DirectFileUploadCommand(identity, data.filename(), data.mime(),
                        (long) bytes.length, hash, ROLE, BIZ_TYPE, binding, ROLE, FileVisibility.INTERNAL,
                        FileSensitivityLevel.INTERNAL, uploadKey, new ByteArrayInputStream(bytes)));
                if (!hash.equals(asset.checksumSha256())) { throw new InvalidAttachment(); }
                parts.add(new ImContent.Part(ImMessageKind.ATTACHMENT, null, asset.fileCode(), asset.fileId(),
                        BIZ_TYPE, binding, null, asset.originalFilename()));
            }
            return new ImContent(parts);
        } catch (InvalidAttachment | FileValidationException | FileAccessDeniedException | FileNotFoundException rejected) {
            throw new ImException("IM_PROVIDER_ATTACHMENT_INVALID");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new ImException("IM_PROVIDER_ATTACHMENT_UNAVAILABLE");
        } catch (IOException temporaryFailure) {
            throw new ImException("IM_PROVIDER_ATTACHMENT_UNAVAILABLE");
        }
    }

    List<AttachmentData> outbound(SecurityContext identity, ImContent content) {
        var attachments = content.parts().stream().filter(part -> part.kind() == ImMessageKind.ATTACHMENT).toList();
        if (attachments.size() > MAX_FILES) { throw new ImException("IM_PROVIDER_ATTACHMENT_INVALID"); }
        int remaining = MAX_BATCH_BYTES;
        var result = new ArrayList<AttachmentData>();
        for (var part : attachments) {
            if (remaining == 0) { throw new ImException("IM_PROVIDER_ATTACHMENT_INVALID"); }
            var access = new ReadFileContentForAccessCommand(identity, part.fileCode(), FileAccessAction.DOWNLOAD,
                    part.bizType(), part.bizId(), allowedTypes);
            try {
                var expected = files.describeContentAccess(access);
                if (expected.sizeBytes() == null || expected.sizeBytes() <= 0 || expected.sizeBytes() > remaining
                        || expected.sizeBytes() > MAX_FILE_BYTES
                        || (part.fileId() != null && !part.fileId().equals(expected.fileId()))) {
                    throw new ImException("IM_PROVIDER_ATTACHMENT_INVALID");
                }
                var data = files.readContentForAccessBounded(access, Math.min(MAX_FILE_BYTES, remaining));
                byte[] bytes = data.bytes();
                if (bytes.length != expected.sizeBytes() || expected.checksumSha256() == null
                        || !expected.checksumSha256().equals(Sha256Digests.bytes(bytes))) {
                    throw new ImException("IM_PROVIDER_ATTACHMENT_INVALID");
                }
                remaining -= bytes.length;
                result.add(new AttachmentData(filename(data.filename(), "file"), data.contentType(), bytes));
            } catch (FileAccessDeniedException | FileValidationException | FileNotFoundException rejected) {
                throw new ImException("IM_PROVIDER_ATTACHMENT_INVALID");
            }
        }
        return List.copyOf(result);
    }

    static void validate(List<Attachment> attachments) throws InvalidAttachment {
        if (attachments.size() > MAX_FILES) { throw new InvalidAttachment(); }
        long declared = 0;
        for (var item : attachments) {
            if (!item.reference().isObject() || item.reference().isEmpty() || item.reference().toString().length() > 8192
                    || item.size() < -1 || item.size() > MAX_FILE_BYTES) { throw new InvalidAttachment(); }
            declared += Math.max(0, item.size());
        }
        if (declared > MAX_BATCH_BYTES) { throw new InvalidAttachment(); }
    }

    public static AttachmentData downloaded(ImProviderAdapter.Transport.Response response, Attachment attachment)
            throws IOException {
        if (response.status() == 429 || response.status() >= 500) { throw new IOException("IM_PROVIDER_ATTACHMENT_UNAVAILABLE"); }
        if (response.status() != 200 || response.size() == 0) { throw new InvalidAttachment(); }
        String type = response.header("content-type");
        String normalized = FileContentTypeSupport.normalizeDeclared(type);
        if ("application/json".equals(normalized) || "text/html".equals(normalized)) { throw new InvalidAttachment(); }
        return new AttachmentData(attachment.filename(), type, response.body());
    }

    public static URI trustedUrl(String raw, Predicate<String> allowedHost) throws InvalidAttachment {
        try {
            var url = URI.create(raw);
            if (raw.length() <= 8192 && "https".equals(url.getScheme()) && url.getHost() != null
                    && (url.getPort() == -1 || url.getPort() == 443) && url.getUserInfo() == null
                    && url.getFragment() == null && url.normalize().equals(url)
                    && allowedHost.test(url.getHost().toLowerCase(Locale.ROOT))) {
                return url;
            }
        } catch (IllegalArgumentException invalid) {
            throw new InvalidAttachment();
        }
        throw new InvalidAttachment();
    }

    public static String filename(String name, String fallback) {
        if (name == null) { return fallback; }
        String clean = name.replace('\\', '/');
        clean = clean.substring(clean.lastIndexOf('/') + 1)
                .replaceAll("[\\p{Cntrl}\\p{Cf}\"<>]", "").strip();
        if (clean.isBlank() || ".".equals(clean) || "..".equals(clean) || clean.length() > 255) { return fallback; }
        return clean;
    }

    static String contentType(byte[] bytes, String received, String declared, boolean image, Set<String> allowed)
            throws InvalidAttachment {
        String detected = FileContentTypeSupport.detectContentType(bytes);
        if (bytes.length >= 6 && bytes[0] == 'G' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == '8'
                && (bytes[4] == '7' || bytes[4] == '9') && bytes[5] == 'a') {
            detected = "image/gif";
        }
        if (image && !detected.startsWith("image/")) { throw new InvalidAttachment(); }
        String promised = FileContentTypeSupport.normalizeDeclared(declared);
        String advertised = FileContentTypeSupport.normalizeDeclared(received);
        String selected = !OCTETS.equals(detected) ? detected : !OCTETS.equals(promised) ? promised : advertised;
        if (selected.startsWith("image/") || "application/pdf".equals(selected) || "application/zip".equals(selected)) {
            if (!selected.equals(detected)) { throw new InvalidAttachment(); }
        }
        if ("text/plain".equals(selected)) {
            try { StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)); }
            catch (CharacterCodingException invalid) { throw new InvalidAttachment(); }
        }
        if (!allowed.contains(selected) || Set.of("text/html", "image/svg+xml", "application/javascript",
                "application/json", "application/xml", "text/xml").contains(selected)) {
            throw new InvalidAttachment();
        }
        return selected;
    }
}
