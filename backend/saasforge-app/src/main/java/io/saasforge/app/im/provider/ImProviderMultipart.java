package io.saasforge.app.im.provider;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;

/** Bounded multipart builder for provider-owned field names. */
public final class ImProviderMultipart {
    private final ByteArrayOutputStream body = new ByteArrayOutputStream();
    private final String boundary = "saasforge-im-" + UUID.randomUUID();

    public ImProviderMultipart field(String key, String value) {
        part(key, null, null, null);
        write(value);
        write("\r\n");
        return this;
    }

    public ImProviderMultipart file(String key, ImProviderAdapter.AttachmentData data) {
        return file(key, data, false);
    }

    public ImProviderMultipart file(String key, ImProviderAdapter.AttachmentData data, boolean includeFileLength) {
        String filename = ImProviderAttachments.filename(data.filename(), "attachment");
        if (!data.mime().matches("[a-zA-Z0-9.+-]+/[a-zA-Z0-9.+-]+")
                || data.size() == 0 || data.size() > ImProviderAttachments.MAX_FILE_BYTES) {
            throw new IllegalArgumentException("IM_PROVIDER_MULTIPART_INVALID");
        }
        part(key, filename, data.mime(), includeFileLength ? data.size() : null);
        body.writeBytes(data.bytes());
        if (body.size() > ImProviderAttachments.MAX_BATCH_BYTES + 65536) {
            throw new IllegalArgumentException("IM_PROVIDER_MULTIPART_INVALID");
        }
        write("\r\n");
        return this;
    }

    private void part(String key, String filename, String mime, Integer fileLength) {
        if (!key.matches("[a-zA-Z0-9_]+")) { throw new IllegalArgumentException("IM_PROVIDER_MULTIPART_INVALID"); }
        write("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + key + "\"");
        if (filename != null) {
            write("; filename=\"" + filename + "\"");
            if (fileLength != null) { write("; filelength=" + fileLength); }
            write("\r\nContent-Type: " + mime);
        }
        write("\r\n\r\n");
    }

    private void write(String text) { body.writeBytes(text.getBytes(StandardCharsets.UTF_8)); }

    public byte[] bytes() {
        write("--" + boundary + "--\r\n");
        return body.toByteArray();
    }

    public Map<String, String> headers() {
        return Map.of("Content-Type", "multipart/form-data; boundary=" + boundary, "Accept", "application/json");
    }
}
