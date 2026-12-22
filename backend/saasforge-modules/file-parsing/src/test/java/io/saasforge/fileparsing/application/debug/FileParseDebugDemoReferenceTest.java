package io.saasforge.fileparsing.application.debug;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.fileparsing.core.debug.FileParseGoldenComparator;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class FileParseDebugDemoReferenceTest {
    @Test
    void sampleArchiveAndReferenceRemainDeterministicAndDefensive() throws Exception {
        var reference = new FileParseDebugDemoReference();
        byte[] original = reference.sampleBytes();
        assertThat(reference.sampleBytes()).isEqualTo(original);
        assertThat(reference.view().sampleChecksumSha256()).isEqualTo(Sha256Digests.bytes(original));
        var names = new ArrayList<String>(); var texts = new ArrayList<String>();
        try (var zip = new ZipInputStream(new ByteArrayInputStream(original), StandardCharsets.UTF_8)) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                names.add(entry.getName()); texts.add(new String(zip.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        assertThat(names).containsExactly("01-primary.txt", "02-short.txt");
        assertThat(texts.getFirst().length()).isGreaterThanOrEqualTo(80);
        assertThat(texts.getLast().length()).isBetween(1, 79);
        assertThat(reference.view().expected().at("/pages/0/text").asString()).isEqualTo(texts.getFirst());
        assertThat(reference.view().expected().at("/pages/1/text").asString()).isEqualTo(texts.getLast());
        assertThat(reference.view().assertions().expectedPageCount()).isEqualTo(2);
        assertThat(reference.view().assertions().expectedCandidateCount()).isEqualTo(1);
        original[0] = 0;
        assertThat(reference.sampleBytes()[0]).isEqualTo((byte) 'P');
        var mutable = (tools.jackson.databind.node.ObjectNode) reference.view().expected();
        mutable.remove("pages");
        assertThat(reference.view().expected().has("pages")).isTrue();
    }

    @Test
    void goldenIgnoresOnlyDynamicIdsAndRejectsTextOrderChecksumAndCountChanges() {
        var view = new FileParseDebugDemoReference().view();
        var comparator = new FileParseGoldenComparator();
        comparator.validateExpected(view.expected(), view.assertions());
        var actual = (tools.jackson.databind.node.ObjectNode) view.expected();
        ((tools.jackson.databind.node.ObjectNode) actual.at("/pages/0/sourceReferences/0")).put("artifactId", "9007199254740999");
        ((tools.jackson.databind.node.ObjectNode) actual.at("/pages/1/sourceReferences/0")).put("debugTechnicalFileId", "9007199254741000");
        var counts = new FileParseGoldenComparator.Counts(2, 1);
        assertThat(comparator.compare(view.expected(), actual, view.assertions(), null, counts).status()).isEqualTo(FileParseGoldenComparator.Status.PASS);
        for (String pointer : List.of("/pages/0/text", "/pages/0/sourceReferences/0/checksumSha256")) {
            var damaged = actual.deepCopy();
            ((tools.jackson.databind.node.ObjectNode) damaged.at(pointer.substring(0, pointer.lastIndexOf('/')))).put(pointer.substring(pointer.lastIndexOf('/') + 1), "changed");
            assertThat(comparator.compare(view.expected(), damaged, view.assertions(), null, counts).status()).isEqualTo(FileParseGoldenComparator.Status.FAIL);
        }
        var reversed = actual.deepCopy();
        var pages = (tools.jackson.databind.node.ArrayNode) reversed.path("pages");
        var first = pages.get(0).deepCopy(); pages.set(0, pages.get(1).deepCopy()); pages.set(1, first);
        assertThat(comparator.compare(view.expected(), reversed, view.assertions(), null, counts).status()).isEqualTo(FileParseGoldenComparator.Status.FAIL);
        assertThat(comparator.compare(view.expected(), actual, view.assertions(), null, new FileParseGoldenComparator.Counts(1, 1)).status()).isEqualTo(FileParseGoldenComparator.Status.FAIL);
        assertThat(comparator.compare(view.expected(), actual, view.assertions(), null, new FileParseGoldenComparator.Counts(2, 2)).status()).isEqualTo(FileParseGoldenComparator.Status.FAIL);
    }
}
