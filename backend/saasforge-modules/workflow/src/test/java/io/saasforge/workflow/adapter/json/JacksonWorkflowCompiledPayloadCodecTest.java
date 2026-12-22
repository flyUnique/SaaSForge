package io.saasforge.workflow.adapter.json;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.workflow.core.graph.CompiledWorkflowRelease;
import io.saasforge.workflow.core.template.WorkflowTemplateContentHasher;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JacksonWorkflowCompiledPayloadCodecTest {

    private static final String AUTHORING_DIGEST = "sha256:" + "a".repeat(64);

    private final ObjectMapper objectMapper = new tools.jackson.databind.json.JsonMapper();
    private final WorkflowTemplateContentHasher hasher = new WorkflowTemplateContentHasher(objectMapper);
    private final JacksonWorkflowCompiledPayloadCodec codec = new JacksonWorkflowCompiledPayloadCodec(
            objectMapper,
            hasher
    );

    @Test
    void roundTripsSchemaV1AsImmutableRawReleaseAndPreservesNulls() {
        Map<String, Object> raw = validRawPayload();
        CompiledWorkflowRelease release = release(raw);

        Map<String, Object> encoded = codec.encode(release);
        CompiledWorkflowRelease decoded = codec.decodePublished(encoded);

        assertThat(encoded).containsEntry("schemaVersion", 1);
        assertThat(objectMap(encoded.get("release")))
                .containsEntry("authoringDigest", AUTHORING_DIGEST)
                .containsEntry("contentHash", release.contentHash());
        assertThat(decoded).isEqualTo(release);
        assertThat(decoded.compiledPayload()).doesNotContainKey("schemaVersion");
        assertThat(objectMap(decoded.compiledPayload().get("release")))
                .containsOnlyKeys("authoringDigest");
        assertThat(objectList(objectMap(decoded.compiledPayload().get("extensions")).get("nullable")))
                .containsExactly("kept", null);

        assertThatThrownBy(() -> release.compiledPayload().put("mutated", true))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> objectMap(release.compiledPayload().get("conditions")).put("mutated", true))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> objectList(objectMap(release.compiledPayload().get("extensions"))
                .get("nullable")).add("mutated"))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> encoded.put("mutated", true))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> decoded.compiledPayload().put("mutated", true))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void preservesUnknownRootExtensionsButExcludesThemFromReleaseHash() {
        CompiledWorkflowRelease original = release(validRawPayload());
        Map<String, Object> encoded = mutableCopy(codec.encode(original));
        encoded.put("extensions", Map.of(
                "future",
                Map.of(
                        "revision", 2,
                        "digest", Map.of("vendor", true),
                        "futureDigest", "vendor-opaque-v2"
                )
        ));

        CompiledWorkflowRelease decoded = codec.decodePublished(encoded);

        assertThat(decoded.contentHash()).isEqualTo(original.contentHash());
        assertThat(decoded.compiledPayload())
                .containsEntry("extensions", Map.of(
                        "future",
                        Map.of(
                                "revision", 2,
                                "digest", Map.of("vendor", true),
                                "futureDigest", "vendor-opaque-v2"
                        )
                ));
        assertThat(codec.encode(decoded)).containsEntry(
                "extensions",
                Map.of("future", Map.of(
                        "revision", 2,
                        "digest", Map.of("vendor", true),
                        "futureDigest", "vendor-opaque-v2"
                ))
        );
    }

    @Test
    void rejectsTamperingOfEveryExecutionSection() {
        CompiledWorkflowRelease original = release(validRawPayload());
        Map<String, Object> encoded = codec.encode(original);

        for (String section : List.of("graph", "conditions", "edgeInputMappings")) {
            Map<String, Object> tampered = mutableCopy(encoded);
            tampered.put(section, Map.of("tampered", true));
            assertThatThrownBy(() -> codec.decodePublished(tampered))
                    .as(section)
                    .isInstanceOf(IllegalArgumentException.class);
        }

        Map<String, Object> tamperedAuthoring = mutableCopy(encoded);
        Map<String, Object> release = new LinkedHashMap<>(objectMap(tamperedAuthoring.get("release")));
        release.put("authoringDigest", digest('b'));
        tamperedAuthoring.put("release", release);
        assertThatThrownBy(() -> codec.decodePublished(tamperedAuthoring))
                .isInstanceOf(IllegalArgumentException.class);

        Map<String, Object> wrongHash = mutableCopy(encoded);
        Map<String, Object> wrongHashRelease = new LinkedHashMap<>(objectMap(wrongHash.get("release")));
        wrongHashRelease.put("contentHash", digest('f'));
        wrongHash.put("release", wrongHashRelease);
        assertThatThrownBy(() -> codec.decodePublished(wrongHash))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void failsClosedForEmptyUnknownOrStructurallyInvalidEnvelopes() {
        Map<String, Object> encoded = codec.encode(release(validRawPayload()));
        List<Map<String, Object>> invalid = new ArrayList<>();
        invalid.add(Map.of());
        invalid.add(Map.of("schemaVersion", 2));

        for (String missing : List.of("graph", "conditions", "edgeInputMappings", "release")) {
            Map<String, Object> copy = mutableCopy(encoded);
            copy.remove(missing);
            invalid.add(copy);
        }
        for (String section : List.of("graph", "conditions", "edgeInputMappings", "release")) {
            Map<String, Object> copy = mutableCopy(encoded);
            copy.put(section, List.of());
            invalid.add(copy);
        }
        Map<String, Object> missingHash = mutableCopy(encoded);
        missingHash.put("release", Map.of("authoringDigest", AUTHORING_DIGEST));
        invalid.add(missingHash);
        Map<String, Object> blankHash = mutableCopy(encoded);
        blankHash.put("release", Map.of("authoringDigest", AUTHORING_DIGEST, "contentHash", " "));
        invalid.add(blankHash);

        for (Map<String, Object> payload : invalid) {
            assertThatThrownBy(() -> codec.decodePublished(payload))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void rejectsMalformedDigestsIncludingKnownGraphAndReleaseMetadata() {
        Map<String, Object> encoded = codec.encode(release(validRawPayload()));

        for (String malformed : List.of(
                "sha256:ABCDEF",
                "sha256:" + "A".repeat(64),
                "md5:" + "a".repeat(64),
                "sha256:" + "a".repeat(63),
                "sha256:" + "g".repeat(64)
        )) {
            for (String field : List.of(
                    "normalizedExpressionDigest",
                    "functionRegistryDigest",
                    "contextSchemaDigest",
                    "policyDigest",
                    "sourceDigest"
            )) {
                Map<String, Object> badRuleDigest = mutableCopy(encoded);
                Map<String, Object> malformedPlan = providerPlan();
                malformedPlan.put(field, malformed);
                badRuleDigest.put("conditions", Map.of("condition", malformedPlan));
                assertThatThrownBy(() -> codec.decodePublished(badRuleDigest))
                        .as(field + " " + malformed)
                        .isInstanceOf(IllegalArgumentException.class);
            }

            Map<String, Object> badGraphDigest = mutableCopy(encoded);
            badGraphDigest.put("graph", Map.of("graphDigest", malformed));
            assertThatThrownBy(() -> codec.decodePublished(badGraphDigest))
                    .as("graph " + malformed)
                    .isInstanceOf(IllegalArgumentException.class);

            Map<String, Object> badReleaseDigest = mutableCopy(encoded);
            badReleaseDigest.put("release", Map.of(
                    "authoringDigest", malformed,
                    "contentHash", objectMap(encoded.get("release")).get("contentHash")
            ));
            assertThatThrownBy(() -> codec.decodePublished(badReleaseDigest))
                    .as("release " + malformed)
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void rejectsUnknownNestedExecutionFieldsEvenWhenContentHashWasRecomputed() {
        Map<String, Object> raw = validRawPayload();
        raw.put("graph", Map.of(
                "graphDigest", digest('6'),
                "startNodeKey", "startDigest",
                "edgeKey", "reviewDigest",
                "businessDigest", "business-value",
                "nodes", Map.of("graphDigest", Map.of("nodeKey", "future-node"))
        ));
        Map<String, Object> condition = new LinkedHashMap<>(providerPlan());
        condition.put("nodeKey", "conditionDigest");
        condition.put("customerDigest", "customer-owned-value");
        raw.put("conditions", Map.of("sourceDigest", condition));
        raw.put("edgeInputMappings", Map.of(
                "edgeDigest",
                Map.of("documentDigest", Map.of("source", "$.document.digest", "required", true))
        ));

        assertThatThrownBy(() -> codec.encode(release(raw))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsUtf16ReplacementCollisionBeforePublishedHashVerification() {
        Map<String, Object> raw = validRawPayload();
        Map<String, Object> tampered = mutableCopy(codec.encode(release(raw)));
        tampered.put("conditions", Map.of("condition", Map.of("source", "\uD800")));

        assertThatThrownBy(() -> codec.decodePublished(tampered))
                .isInstanceOf(IllegalArgumentException.class);

        for (String unpaired : List.of("\uD800", "\uDC00")) {
            Map<String, Object> badExtensionValue = mutableCopy(codec.encode(release(validRawPayload())));
            badExtensionValue.put("extensions", Map.of("opaque", unpaired));
            assertThatThrownBy(() -> codec.decodePublished(badExtensionValue))
                    .as("opaque value " + Integer.toHexString(unpaired.charAt(0)))
                    .isInstanceOf(IllegalArgumentException.class);

            Map<String, Object> badExtensionKey = mutableCopy(codec.encode(release(validRawPayload())));
            badExtensionKey.put("extensions", Map.of(unpaired, "opaque"));
            assertThatThrownBy(() -> codec.decodePublished(badExtensionKey))
                    .as("opaque key " + Integer.toHexString(unpaired.charAt(0)))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void rejectsForbiddenJavaBeanTypeAndSerializationMetadataRecursively() {
        for (String key : List.of(
                "@class", "@type", "$type", "class", "className", "javaClass",
                "bean", "beanName", "providerClass", "serialVersionUID", "serializedObject"
        )) {
            Map<String, Object> raw = validRawPayload();
            raw.put("extensions", Map.of("nested", Map.of(key, "java.lang.Runtime")));

            assertThatThrownBy(() -> codec.encode(releaseWithoutEncoding(raw)))
                    .as(key)
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void rejectsPojoSetArrayCustomNumberNonFiniteAndNonStringKeysBeforeObjectMapping() {
        ExplosivePojo pojo = new ExplosivePojo();
        List<Object> hostileValues = List.of(
                pojo,
                Set.of("value"),
                new String[]{"value"},
                new OddNumber(),
                Instant.parse("2026-09-01T00:00:00Z"),
                Double.NaN,
                Double.POSITIVE_INFINITY,
                Float.NEGATIVE_INFINITY
        );

        for (Object hostile : hostileValues) {
            Map<String, Object> raw = validRawPayload();
            raw.put("extensions", Map.of("hostile", hostile));
            assertThatThrownBy(() -> codec.encode(releaseWithoutEncoding(raw)))
                    .as(hostile.getClass().getName())
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(pojo.getterCalls()).isZero();

        Map<Object, Object> nonString = new LinkedHashMap<>();
        nonString.put(1, "value");
        Map<String, Object> badKeyEnvelope = mutableCopy(codec.encode(release(validRawPayload())));
        badKeyEnvelope.put("extensions", unsafeMap(nonString));
        assertThatThrownBy(() -> codec.decodePublished(badKeyEnvelope))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsCyclesAndExcessiveDepth() {
        Map<String, Object> cyclic = mutableCopy(codec.encode(release(validRawPayload())));
        Map<String, Object> cycle = new LinkedHashMap<>();
        cycle.put("self", cycle);
        cyclic.put("extensions", cycle);
        assertThatThrownBy(() -> codec.decodePublished(cyclic))
                .isInstanceOf(IllegalArgumentException.class);

        Map<String, Object> tooDeep = mutableCopy(codec.encode(release(validRawPayload())));
        Map<String, Object> root = new LinkedHashMap<>();
        Map<String, Object> current = root;
        for (int index = 0; index < 80; index++) {
            Map<String, Object> next = new LinkedHashMap<>();
            current.put("nested", next);
            current = next;
        }
        tooDeep.put("extensions", root);
        assertThatThrownBy(() -> codec.decodePublished(tooDeep))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void compiledReleaseRejectsCyclesAndExcessiveDepthAtConstruction() {
        Map<String, Object> cyclic = validRawPayload();
        Map<String, Object> cycle = new LinkedHashMap<>();
        cycle.put("self", cycle);
        cyclic.put("extensions", cycle);
        assertThatThrownBy(() -> releaseWithoutEncoding(cyclic))
                .isExactlyInstanceOf(IllegalArgumentException.class);

        Map<String, Object> tooDeep = validRawPayload();
        Map<String, Object> root = new LinkedHashMap<>();
        Map<String, Object> current = root;
        for (int index = 0; index < 80; index++) {
            Map<String, Object> next = new LinkedHashMap<>();
            current.put("nested", next);
            current = next;
        }
        tooDeep.put("extensions", root);
        assertThatThrownBy(() -> releaseWithoutEncoding(tooDeep))
                .isExactlyInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void compiledReleaseAcceptsOnlyJsonSafeValuesAndRetainsNoMutableReferences() {
        ExplosivePojo pojo = new ExplosivePojo();
        for (Object hostile : List.of(
                pojo,
                Set.of("value"),
                new String[]{"value"},
                new OddNumber(),
                Double.NaN,
                Double.POSITIVE_INFINITY,
                Float.NEGATIVE_INFINITY
        )) {
            Map<String, Object> raw = validRawPayload();
            raw.put("extensions", Map.of("hostile", hostile));
            assertThatThrownBy(() -> releaseWithoutEncoding(raw))
                    .as(hostile.getClass().getName())
                    .isExactlyInstanceOf(IllegalArgumentException.class);
        }
        assertThat(pojo.getterCalls()).isZero();

        for (String unpaired : List.of("\uD800", "\uDC00")) {
            Map<String, Object> badValue = validRawPayload();
            badValue.put("extensions", Map.of("value", unpaired));
            assertThatThrownBy(() -> releaseWithoutEncoding(badValue))
                    .isExactlyInstanceOf(IllegalArgumentException.class);

            Map<String, Object> badKey = validRawPayload();
            badKey.put("extensions", Map.of(unpaired, "value"));
            assertThatThrownBy(() -> releaseWithoutEncoding(badKey))
                    .isExactlyInstanceOf(IllegalArgumentException.class);
        }

        Map<Object, Object> nonString = new LinkedHashMap<>();
        nonString.put(1, "value");
        Map<String, Object> badKey = validRawPayload();
        badKey.put("extensions", unsafeMap(nonString));
        assertThatThrownBy(() -> releaseWithoutEncoding(badKey))
                .isExactlyInstanceOf(IllegalArgumentException.class);

        List<Object> mutableList = new ArrayList<>();
        mutableList.add(null);
        mutableList.add((byte) 1);
        mutableList.add((short) 2);
        mutableList.add(3);
        mutableList.add(4L);
        mutableList.add(new BigInteger("5"));
        mutableList.add(new BigDecimal("6.00"));
        mutableList.add(7.0F);
        mutableList.add(8.0D);
        mutableList.add("kept");
        Map<String, Object> mutableExtension = new LinkedHashMap<>();
        mutableExtension.put("values", mutableList);
        Map<String, Object> raw = validRawPayload();
        raw.put("extensions", mutableExtension);

        CompiledWorkflowRelease release = releaseWithoutEncoding(raw);
        mutableList.set(9, "mutated");
        mutableExtension.put("added", true);

        Map<String, Object> storedExtension = objectMap(release.compiledPayload().get("extensions"));
        assertThat(storedExtension).doesNotContainKey("added");
        assertThat(objectList(storedExtension.get("values")))
                .containsExactly(null, (byte) 1, (short) 2, 3, 4L, new BigInteger("5"),
                        new BigDecimal("6.00"), 7.0F, 8.0D, "kept");
        assertThatThrownBy(() -> objectList(storedExtension.get("values")).add("mutated"))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void canonicalizesMapOrderAndEquivalentNumbersAcrossCodecBoundaries() {
        Map<String, Object> first = validRawPayload();
        first.put("extensions", Map.of("threshold", new BigDecimal("1.00")));
        Map<String, Object> second = validRawPayload();
        Map<String, Object> reorderedCondition = new LinkedHashMap<>();
        reorderedCondition.put("threshold", 1);
        second.put("extensions", reorderedCondition);

        assertThat(hasher.releaseHash(AUTHORING_DIGEST, first))
                .isEqualTo(hasher.releaseHash(AUTHORING_DIGEST, second));
        assertThat(codec.decodePublished(codec.encode(release(first))).contentHash())
                .isEqualTo(codec.decodePublished(codec.encode(release(second))).contentHash());
    }

    private CompiledWorkflowRelease release(Map<String, Object> raw) {
        return new CompiledWorkflowRelease(raw, hasher.releaseHash(AUTHORING_DIGEST, raw));
    }

    private CompiledWorkflowRelease releaseWithoutEncoding(Map<String, Object> raw) {
        return new CompiledWorkflowRelease(raw, digest('f'));
    }

    private Map<String, Object> validRawPayload() {
        return WorkflowCompiledWireFixtures.raw();
    }

    private Map<String, Object> providerPlan() {
        Map<String, Object> condition = new LinkedHashMap<>();
        condition.put("providerCode", "AVIATOR");
        condition.put("providerContractVersion", "1");
        condition.put("dialectVersion", "SAFE_V1");
        condition.put("engineArtifactVersion", "5.4.4");
        condition.put("securityProfileVersion", "AVIATOR_SAFE_V1");
        condition.put("normalizedExpressionDigest", digest('1'));
        condition.put("functionRegistryDigest", digest('2'));
        condition.put("contextSchemaDigest", digest('3'));
        condition.put("policyDigest", digest('4'));
        condition.put("sourceDigest", digest('5'));
        condition.put("source", "input.risk == 'HIGH'");
        return condition;
    }

    private Map<String, Object> mutableCopy(Map<String, Object> value) {
        return objectMapper.convertValue(value, new tools.jackson.core.type.TypeReference<>() {
        });
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> objectMap(Object value) {
        return (Map<String, Object>) value;
    }

    @SuppressWarnings("unchecked")
    private List<Object> objectList(Object value) {
        return (List<Object>) value;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private Map<String, Object> unsafeMap(Map<?, ?> value) {
        return (Map) value;
    }

    private String digest(char value) {
        return "sha256:" + String.valueOf(value).repeat(64);
    }

    private static final class ExplosivePojo {

        private final AtomicInteger getterCalls = new AtomicInteger();

        public String getValue() {
            getterCalls.incrementAndGet();
            throw new AssertionError("ObjectMapper must never invoke this getter");
        }

        int getterCalls() {
            return getterCalls.get();
        }
    }

    private static final class OddNumber extends Number {

        @Override
        public int intValue() {
            return 1;
        }

        @Override
        public long longValue() {
            return 1L;
        }

        @Override
        public float floatValue() {
            return 1F;
        }

        @Override
        public double doubleValue() {
            return 1D;
        }
    }
}
