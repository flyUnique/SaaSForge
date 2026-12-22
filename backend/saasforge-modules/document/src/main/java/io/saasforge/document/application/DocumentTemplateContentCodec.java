package io.saasforge.document.application;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.document.domain.DocumentTemplateContent;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;
import io.saasforge.common.json.JsonContractSupport;
import java.nio.charset.StandardCharsets;

public final class DocumentTemplateContentCodec {
    public static final int MAXIMUM_SNAPSHOT_BYTES = 256 * 1024;
    private final ObjectMapper json;

    public DocumentTemplateContentCodec(ObjectMapper json) {
        this.json = JsonContractSupport.strictCopy(json).rebuild().enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS).build();
    }

    public String encode(DocumentTemplateContent content) {
        try {
            String snapshot = json.writeValueAsString(content);
            requireSnapshotBudget(snapshot);
            return snapshot;
        } catch (JacksonException failure) { throw new IllegalArgumentException("Document metadata cannot be encoded", failure); }
    }

    public DocumentTemplateContent decode(String snapshot) {
        requireSnapshotBudget(snapshot);
        try { return json.readValue(snapshot, DocumentTemplateContent.class); }
        catch (JacksonException failure) { throw new IllegalArgumentException("Document metadata snapshot is invalid", failure); }
    }

    public String digest(String snapshot) { return digest(snapshot.getBytes(StandardCharsets.UTF_8)); }
    public String digest(byte[] content) {
        return Sha256Digests.bytes(content);
    }

    private static void requireSnapshotBudget(String snapshot) {
        if (snapshot == null || snapshot.getBytes(StandardCharsets.UTF_8).length > MAXIMUM_SNAPSHOT_BYTES)
            throw new IllegalArgumentException("Document metadata snapshot exceeds 256 KiB");
    }
}
