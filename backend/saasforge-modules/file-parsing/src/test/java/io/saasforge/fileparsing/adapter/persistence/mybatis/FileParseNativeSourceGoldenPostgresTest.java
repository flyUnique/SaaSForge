package io.saasforge.fileparsing.adapter.persistence.mybatis;

import io.saasforge.fileparsing.application.debug.FileParseDebugCaseCommands;
import io.saasforge.fileparsing.application.debug.FileParseDebugSourceSelectionQuery;
import io.saasforge.fileparsing.application.preprocess.FileParseExpectedChildPlanner;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseGoldenAssertions;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Uses the real built-in producer, durable PostgreSQL ledger, file authorization and Golden publication. */
class FileParseNativeSourceGoldenPostgresTest extends FileParseDebugComparePostgresSupport {
    private void nativeSource(String type) {
        normalSource=true;
        normalNative=true;
        byte[] bytes=(type.equals("application/json")?"{\"name\":\"测试\",\"amount\":12.40}":type.equals("text/csv")?"name,value\n测试,001\n":"\ufeffnative 测试 🧪")
                .getBytes(StandardCharsets.UTF_8);
        if (type.equals("application/zip")) bytes=new io.saasforge.fileparsing.application.debug.FileParseDebugDemoReference().sampleBytes();
        sourceFormat(type,bytes,"builtin.native-extract");
    }

    private FileParseDebugSourceSelectionQuery catalog() {
        return new FileParseDebugSourceSelectionQuery(caseSource,targets,units,artifacts,groups,relations,receipts,preprocess,
                new FileParseExpectedChildPlanner(null,null,null,null,JSON),JSON);
    }

    @ParameterizedTest
    @ValueSource(strings={"text/plain","application/json","text/csv","application/zip"})
    void actualNativeProducerPublishesGoldenRevisionWithVerifiedLedgerAndOriginalContent(String type) {
        nativeSource(type);
        try (var fixture=fixture(false)) {
            assertThat(fixture.count()).hasValue(0);
            var options=catalog().items(context(10,7),100L,"root",FileParseDebugRecords.Mode.PARSE_COMPARE,0,0,100);
            assertThat(options.pages()).hasSize(type.equals("application/zip")?2:1).allSatisfy(page -> {
                assertThat(page.role()).isEqualTo(FileParseArtifactRole.NATIVE_TEXT);
                assertThat(page.selectable()).isTrue();
                assertThat(preprocess.findByOutputArtifactId(SCOPE,page.artifactId())).isPresent();
            });
            assertThat(options.replay()).anySatisfy(replay -> {
                assertThat(replay.role()).isEqualTo(FileParseArtifactRole.EXTRACTED_JSON);
                assertThat(replay.selectable()).isTrue();
            });
            var owner=cases.create(context(10,7),new FileParseDebugCaseCommands.Create("native-golden","",List.of()));
            var revision=cases.append(context(10,7),owner.caseId(),new FileParseDebugCaseCommands.Append(0,selectedRoot,
                    FileParseDebugRecords.Mode.PARSE_COMPARE,JSON.readTree("{}"),FileParseGoldenAssertions.exact()));
            assertThat(cases.frozen(revision).sourceDigest()).matches("[0-9a-f]{64}");
            assertThat(fixture.count()).hasValue(0);
            for (long[] other:List.of(new long[]{11,7},new long[]{10,8}))
                assertThatThrownBy(() -> caseSource.prepareCaseHttp(context(other[0],other[1]),selectedRoot,FileParseDebugRecords.Mode.PARSE_COMPARE))
                        .isInstanceOf(RuntimeException.class);
            jdbc.update("update file_parse_preprocess_unit set result_digest=? where output_artifact_id=?","f".repeat(64),options.pages().getFirst().artifactId());
            assertThatThrownBy(() -> caseSource.prepareCaseHttp(context(10,7),selectedRoot,FileParseDebugRecords.Mode.PARSE_COMPARE))
                    .isInstanceOf(RuntimeException.class);
        }
    }

    @Test
    void historicalNativeArtifactWithoutProducerRemainsUnavailableAndCannotBeAdmitted() {
        nativeSource("text/plain");
        try (var fixture=fixture(false)) {
            jdbc.update("delete from file_parse_preprocess_unit_output");
            jdbc.update("delete from file_parse_preprocess_unit");
            var options=catalog().items(context(10,7),100L,"root",FileParseDebugRecords.Mode.PARSE_COMPARE,0,0,100);
            assertThat(options.pages()).singleElement().satisfies(page -> {
                assertThat(page.selectable()).isFalse();
                assertThat(page.availability()).isEqualTo("PREPROCESS_PRODUCER_UNAVAILABLE");
            });
            assertThat(options.replay()).isNotEmpty().allSatisfy(replay -> assertThat(replay.selectable()).isFalse());
            assertThatThrownBy(() -> caseSource.prepareCaseHttp(context(10,7),selectedRoot,FileParseDebugRecords.Mode.PARSE_COMPARE))
                    .isInstanceOf(RuntimeException.class).hasMessageContaining("PREPROCESS_UNIT");
            assertThat(fixture.count()).hasValue(0);
        }
    }
}
