package io.saasforge.sandbox.adapter.payload;

import io.saasforge.sandbox.adapter.crypto.SandboxCredentialCipher;
import io.saasforge.security.crypto.EncryptedCredential;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.nio.charset.StandardCharsets;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.util.Base64;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Stores ordinary content as exact JSON/text and encrypts only provider-declared credential fields. */
public final class SandboxCredentialContentCodec {
    private final ObjectMapper mapper = new tools.jackson.databind.json.JsonMapper();
    private final SandboxCredentialCipher cipher;

    public SandboxCredentialContentCodec(SandboxCredentialCipher cipher) {
        this.cipher = Objects.requireNonNull(cipher, "cipher");
    }

    private SandboxCredentialContentCodec() {
        this.cipher = null;
    }

    static SandboxCredentialContentCodec withoutCredentials() {
        return new SandboxCredentialContentCodec();
    }

    private void requireCredentialSupport(Set<String> fields) {
        if (cipher == null && !fields.isEmpty()) {
            throw new IllegalArgumentException("sandbox binding must contain only ordinary metadata");
        }
    }

    public StoredContent encode(byte[] content, Set<String> credentialFields, String... context) {
        Objects.requireNonNull(content, "content");
        Objects.requireNonNull(credentialFields, "credentialFields");
        requireCredentialSupport(credentialFields);
        String text;
        ContentEncoding encoding;
        try {
            text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(content)).toString();
            encoding = ContentEncoding.UTF8;
        } catch (CharacterCodingException ex) {
            if (!credentialFields.isEmpty()) {
                throw new IllegalArgumentException("credential-bearing sandbox content must be UTF-8 JSON");
            }
            text = Base64.getEncoder().encodeToString(content);
            encoding = ContentEncoding.BASE64;
        }
        Map<String, EncryptedCredential> credentials = new LinkedHashMap<>();
        if (!credentialFields.isEmpty()) {
            ObjectNode document = object(text);
            for (String field : credentialFields) {
                if (!document.has(field)) {
                    throw new IllegalArgumentException("declared sandbox credential field is missing");
                }
                JsonNode value = document.get(field);
                if (!value.isNull()) {
                    byte[] secret = json(value).getBytes(StandardCharsets.UTF_8);
                    try {
                        credentials.put(field, cipher.encrypt(secret, fieldContext(context, field)));
                    } finally {
                        Arrays.fill(secret, (byte) 0);
                    }
                    document.putNull(field);
                }
            }
            text = json(document);
        }
        return new StoredContent(text, credentialFields, credentials, List.of(context), encoding);
    }

    public byte[] decode(StoredContent stored, String... context) {
        Objects.requireNonNull(stored, "stored");
        if (!stored.context().equals(List.of(context))
                || !stored.credentialFields().containsAll(stored.credentials().keySet())) {
            throw new IllegalArgumentException("sandbox content does not match its trusted context");
        }
        requireCredentialSupport(stored.credentialFields());
        String text = stored.content();
        if (stored.encoding() == ContentEncoding.BASE64) {
            if (!stored.credentialFields().isEmpty() || !stored.credentials().isEmpty()) {
                throw new IllegalArgumentException("binary sandbox content cannot contain JSON credential fields");
            }
            return Base64.getDecoder().decode(text);
        }
        if (!stored.credentialFields().isEmpty()) {
            ObjectNode document = object(text);
            for (String field : stored.credentialFields()) {
                if (!document.has(field) || !document.get(field).isNull()) {
                    throw new IllegalArgumentException("sandbox credential must be stored separately from content");
                }
                EncryptedCredential encrypted = stored.credentials().get(field);
                if (encrypted != null) {
                    byte[] secret = cipher.decrypt(encrypted, fieldContext(context, field));
                    try {
                        document.set(field, mapper.readTree(secret));
                    } catch (JacksonException ex) {
                        throw new IllegalArgumentException("sandbox credential cannot be decoded");
                    } finally {
                        Arrays.fill(secret, (byte) 0);
                    }
                }
            }
            text = json(document);
        }
        return text.getBytes(StandardCharsets.UTF_8);
    }

    public String json(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (JacksonException ex) {
            throw new IllegalArgumentException("sandbox storage content cannot be encoded");
        }
    }

    public <T> T read(String json, Class<T> type) {
        try {
            return mapper.readValue(json, type);
        } catch (JacksonException ex) {
            throw new IllegalArgumentException("sandbox storage content cannot be decoded");
        }
    }

    private ObjectNode object(String text) {
        JsonNode node = read(text, JsonNode.class);
        if (!(node instanceof ObjectNode object)) {
            throw new IllegalArgumentException("credential-bearing sandbox content must be a JSON object");
        }
        return object;
    }

    private static String[] fieldContext(String[] context, String field) {
        String[] result = Arrays.copyOf(context, context.length + 1);
        result[context.length] = field;
        return result;
    }

    public enum ContentEncoding { UTF8, BASE64 }

    public record StoredContent(String content, Set<String> credentialFields,
            Map<String, EncryptedCredential> credentials, List<String> context, ContentEncoding encoding) {
        @Override
        public String toString() {
            return "StoredContent[content=[REDACTED], credentials=[REDACTED]]";
        }

        public StoredContent {
            Objects.requireNonNull(content, "content");
            Objects.requireNonNull(encoding, "encoding");
            credentialFields = Set.copyOf(Objects.requireNonNull(credentialFields, "credentialFields"));
            credentials = Map.copyOf(Objects.requireNonNull(credentials, "credentials"));
            context = List.copyOf(Objects.requireNonNull(context, "context"));
        }
    }
}
