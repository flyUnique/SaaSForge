package io.saasforge.fileparsing.adapter.toolflow;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.adapter.toolflow.remote.FileParseToolEnvelopeCodec;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Wire contracts only. No Tool, supplier, output publisher or node acceptance is invoked by decoding. */
class FileParseRemoteToolContractTest {
    final FileParseToolEnvelopeCodec codec=new FileParseToolEnvelopeCodec(JsonContractSupport.strictMapper());
    @Test void persistedSourceUsesTheSameMicrosecondTimestampAsItsOwningNativeLedger() {
        var issued=java.time.Instant.parse("2026-11-01T00:00:00.123456789Z");
        var plan=new io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan("MANAGED_FUNCTION_INVOCATION","function","1","a".repeat(64),"b".repeat(64),"remote",1,issued.plusSeconds(60));
        var snapshot=new io.saasforge.fileparsing.core.toolflow.remote.FileParseRemoteToolSourceSnapshot(
            org.mockito.Mockito.mock(io.saasforge.fileparsing.core.toolflow.remote.FileParseRemoteToolSourceSnapshot.Coordinates.class),plan,java.util.List.of(),issued);
        assertThat(snapshot.issuedAt()).isEqualTo(java.time.Instant.parse("2026-11-01T00:00:00.123456Z"));
    }

    @Test void stageV3EnvelopeIsNotAcceptedAsToolV1() {
        assertThatThrownBy(() -> codec.readToolCompletion("{\"contractVersion\":\"file-parse-stage/v3\",\"invocationCode\":\"old-stage\"}"))
                .isInstanceOf(IllegalArgumentException.class);
    }
    @Test void completeIdentityAndReservedOutputReferencesRoundTripWithoutNativeOrNodeWrites() {
        var completion=codec.readToolCompletion(completion());
        assertThat(completion.identity().owner().scope().tenantId()).isEqualTo(7L);
        assertThat(completion.identity().owner().scope().sourceAppId()).isEqualTo(10L);
        assertThat(completion.identity().nativeReference().id()).isEqualTo(300L);
        assertThat(completion.outputs().getFirst().artifact().fileCode()).isEqualTo("reserved-result");
        assertThat(completion.result().value().path("value").asString()).isEqualTo("ok");
        assertThat(codec.readToolCompletion(codec.writeToolCompletion(completion))).isEqualTo(completion);
        var tree=JsonContractSupport.strictMapper().readTree(codec.writeToolCompletion(completion));
        assertThat(tree.path("identity").path("flowRunId").isString()).isTrue();
        assertThat(tree.path("identity").path("nativeReference").path("id").isString()).isTrue();
    }
    @Test void sandboxToolUsesItsActualCompositeNativeExecutionIdentity() {
        var body = completion().replace("MANAGED_FUNCTION_INVOCATION", "SANDBOX_EXECUTION");
        var result = codec.readToolCompletion(body);
        assertThat(io.saasforge.fileparsing.core.toolflow.remote.VerifiedRemoteExecution.Producer.SANDBOX.nativeKind())
                .isEqualTo(result.identity().nativeReference().kind());
        assertThatThrownBy(() -> codec.readToolCompletion(body.replace("SANDBOX_EXECUTION", "SANDBOX_OPERATION")))
                .isInstanceOf(IllegalArgumentException.class);
    }
    @Test void numericIdsUnknownFieldsAndClaimedLocalArtifactsAreRejected() {
        var json=completion();
        for(String invalid:new String[]{json.replace("\"flowRunId\":\"200\"","\"flowRunId\":200"),
                json.replace("\"id\":\"300\"","\"id\":300"),json.replace("\"sourceAppId\":\"10\"","\"sourceAppId\":10"),
                json.replace("\"jobAttempt\":1","\"jobAttempt\":1.5"),json.replace("\"failure\":null","\"failure\":null,\"createdArtifactIds\":[\"999\"]"),
                json.replace("\"failure\":null","\"failure\":null,\"actorId\":\"9\""),
                json.replace("\"flowRunId\":\"200\"","\"flowRunId\":\"200\",\"flowRunId\":\"201\"")})
            assertThatThrownBy(() -> codec.readToolCompletion(invalid)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void invocationPreservesBusinessValuesAndBoundsEveryReservedTransportSlot() {
        var header=codec.readToolCompletion(completion()).identity();
        var input=new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput(java.util.Map.of("jobId",42,"value","owner 901"),java.util.Map.of(),java.util.List.of());
        var tree=(tools.jackson.databind.node.ObjectNode)JsonContractSupport.strictMapper().valueToTree(header);
        tree.put("inputDigest",io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(JsonContractSupport.strictMapper().valueToTree(input)));
        header=JsonContractSupport.readContract(tree,io.saasforge.fileparsing.core.toolflow.remote.FileParseToolInvocation.Identity.class);
        var upload=new io.saasforge.fileparsing.core.stage.FileParseOutputUpload("reserved-result","EXTRACTED_JSON",java.net.URI.create("https://storage.invalid/upload"),"PUT",
                java.util.Map.of(),java.util.List.of("application/json"),20,true,"result-json",header.deadline());
        var invocation=new io.saasforge.fileparsing.core.toolflow.remote.FileParseToolInvocation("file-parse-tool/v1",header,input,
                new io.saasforge.fileparsing.core.stage.FileParseResourceProfile(1,1,20,30),java.util.List.of(),java.util.List.of(upload));
        var encoded=codec.writeToolInvocation(invocation);
        assertThat(codec.readToolInvocation(encoded)).isEqualTo(invocation);
        var wire=JsonContractSupport.strictMapper().readTree(encoded);
        assertThat(wire.path("input").path("values").path("jobId").isIntegralNumber()).isTrue();
        assertThat(wire.path("identity").path("ownerGeneration").isString()).isTrue();
        var oversized=(tools.jackson.databind.node.ObjectNode)wire.deepCopy();
        ((tools.jackson.databind.node.ObjectNode)oversized.path("outputs").get(0)).put("maximumBytes","200");
        assertThatThrownBy(() -> codec.readToolInvocation(oversized.toString())).isInstanceOf(IllegalArgumentException.class);
        var longer=(tools.jackson.databind.node.ObjectNode)wire.deepCopy();
        ((tools.jackson.databind.node.ObjectNode)longer.path("limits")).put("timeoutSeconds","600");
        assertThatThrownBy(() -> codec.readToolInvocation(longer.toString())).isInstanceOf(IllegalArgumentException.class);
        var invalid=(tools.jackson.databind.node.ObjectNode)wire.deepCopy();
        ((tools.jackson.databind.node.ObjectNode)invalid.path("outputs").get(0)).put("expiresAt","2026-10-31T09:59:00Z");
        assertThatThrownBy(() -> codec.readToolInvocation(invalid.toString())).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void missingZeroGenerationOrFileSizeIsNotAnImplicitlyCompleteIdentity() {
        for(String invalid:new String[]{completion().replace("\"ownerGeneration\":\"0\",", ""),completion().replace("\"sizeBytes\":\"2\",", "")})
            assertThatThrownBy(() -> codec.readToolCompletion(invalid)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void contentEvidenceUsesExistingOutputSlotsAndNeverClaimsAnActorOrLocalEvidenceId() {
        String failed=completion().replace("\"value\":{\"value\":\"ok\"},\"failure\":null",
                "\"value\":null,\"failure\":{\"kind\":\"CONTENT\",\"code\":\"FIELD_MISSING\",\"contentReasons\":[\"FIELD_MISSING\"],\"evidenceSlots\":[\"evidence\"]}");
        assertThatThrownBy(() -> codec.readToolCompletion(failed)).isInstanceOf(IllegalArgumentException.class);
        var valid=failed.replace("\"slotCode\":\"result-json\"","\"slotCode\":\"evidence\"");
        assertThat(JsonContractSupport.strictMapper().treeToValue(JsonContractSupport.strictMapper().readTree(valid).path("result"),
                io.saasforge.fileparsing.core.toolflow.remote.FileParseToolCompletion.Result.class).failure().evidenceSlots()).containsExactly("evidence");
        assertThat(codec.readToolCompletion(valid).result().failure().evidenceSlots()).containsExactly("evidence");
        assertThatThrownBy(() -> codec.readToolCompletion(valid.replace("\"evidenceSlots\":[\"evidence\"]","\"evidenceSlots\":[\"evidence\"],\"evidenceArtifactIds\":[\"99\"]")))
                .isInstanceOf(IllegalArgumentException.class);
    }
    @Test void locallyPublishedContentFailureSurvivesItsDurableJsonRoundTrip() {
        var failure=new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult.Failure(
                io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult.FailureKind.CONTENT,"FIELD_MISSING",
                java.util.Set.of(io.saasforge.fileparsing.core.quality.FileParseContentFailureReason.FIELD_MISSING),java.util.List.of(99L));
        var result=new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult(null,java.util.List.of(99L),java.util.List.of(),failure);
        assertThat(JsonContractSupport.readContract(JsonContractSupport.strictMapper().valueToTree(result),
                io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult.class)).isEqualTo(result);
    }
    @Test void anExplicitJsonNullSuccessRemainsAValueForNullableToolSchemas() {
        var result=io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult.success(JsonContractSupport.strictMapper().nullNode());
        assertThat(JsonContractSupport.readContract(JsonContractSupport.strictMapper().valueToTree(result),
                io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult.class)).isEqualTo(result);
        assertThat(codec.readToolCompletion(completion().replace("\"value\":{\"value\":\"ok\"}","\"value\":null")).result().value().isNull()).isTrue();
    }
    @Test void projectionGroupCoordinatesAreStringsAndNumericWireValuesAreRejected() {
        var original=codec.readToolCompletion(completion());var identity=original.identity();
        var tree=(tools.jackson.databind.node.ObjectNode)JsonContractSupport.strictMapper().valueToTree(identity);
        var owner=(tools.jackson.databind.node.ObjectNode)tree.path("owner");owner.put("owningStage","CLEAN").put("projectionGroupId",9007199254740993L);
        var header=JsonContractSupport.readContract(tree,io.saasforge.fileparsing.core.toolflow.remote.FileParseToolInvocation.Identity.class);
        var changed=new io.saasforge.fileparsing.core.toolflow.remote.FileParseToolCompletion(original.contractVersion(),header,original.result(),original.outputs());
        var encoded=codec.writeToolCompletion(changed);var wire=JsonContractSupport.strictMapper().readTree(encoded);
        assertThat(wire.at("/identity/owner/projectionGroupId").isString()).isTrue();
        assertThat(codec.readToolCompletion(encoded)).isEqualTo(changed);
        ((tools.jackson.databind.node.ObjectNode)wire.at("/identity/owner")).put("projectionGroupId",9007199254740993L);
        assertThatThrownBy(()->codec.readToolCompletion(wire.toString())).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void realPythonToolSdkReturnsAnExactCompletionForEachNativeProducer() throws Exception {
        var sdk=java.nio.file.Path.of("").toAbsolutePath();
        while(sdk!=null && !java.nio.file.Files.isDirectory(sdk.resolve("functions/file-parse-tool-sdk/src")))sdk=sdk.getParent();
        assertThat(sdk).as("repository Tool-v1 SDK must exist").isNotNull();
        for(String kind:java.util.List.of("MANAGED_FUNCTION_INVOCATION","SANDBOX_EXECUTION")) {
            var identity=codec.readToolCompletion(completion().replace("MANAGED_FUNCTION_INVOCATION",kind)).identity();
            var input=new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput(java.util.Map.of("jobId",42),java.util.Map.of(),java.util.List.of());
            var tree=(tools.jackson.databind.node.ObjectNode)JsonContractSupport.strictMapper().valueToTree(identity);
            tree.put("inputDigest",io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(JsonContractSupport.strictMapper().valueToTree(input)));
            identity=JsonContractSupport.readContract(tree,io.saasforge.fileparsing.core.toolflow.remote.FileParseToolInvocation.Identity.class);
            var upload=new io.saasforge.fileparsing.core.stage.FileParseOutputUpload("reserved-result","EXTRACTED_JSON",java.net.URI.create("https://storage.invalid/upload"),"PUT",
                    java.util.Map.of(),java.util.List.of("application/json"),20,true,"result-json",identity.deadline());
            var invocation=new io.saasforge.fileparsing.core.toolflow.remote.FileParseToolInvocation("file-parse-tool/v1",identity,input,
                    new io.saasforge.fileparsing.core.stage.FileParseResourceProfile(1,1,20,30),java.util.List.of(),java.util.List.of(upload));
            var process=new ProcessBuilder("python3","-c", """
                    import json, sys
                    from datetime import datetime
                    sys.path.insert(0, sys.argv[1])
                    from saasforge_file_parse_tool import Invocation
                    body=sys.stdin.read()
                    issued=datetime.fromisoformat(json.loads(body)['identity']['issuedAt'].replace('Z','+00:00'))
                    invocation=Invocation.from_json(body,clock=lambda:issued)
                    output=invocation.output_statement('result-json',b'{}','application/json')
                    print(invocation.complete(invocation.input['values'],[output]))
                    """,sdk.resolve("functions/file-parse-tool-sdk/src").toString()).redirectErrorStream(true).start();
            try {
                try(var stdin=process.getOutputStream()) {stdin.write(codec.writeToolInvocation(invocation).getBytes(java.nio.charset.StandardCharsets.UTF_8));}
                assertThat(process.waitFor(15,java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                var returned=new String(process.getInputStream().readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
                assertThat(process.exitValue()).as(returned).isZero();
                var accepted=codec.readToolCompletion(returned);
                assertThat(accepted.identity()).isEqualTo(identity);
                assertThat(accepted.result().value().path("jobId").isIntegralNumber()).isTrue();
                assertThat(accepted.result().value().path("jobId").intValue()).isEqualTo(42);
                assertThat(accepted.outputs().getFirst().artifact().checksumSha256()).isEqualTo(io.saasforge.common.crypto.Sha256Digests.bytes("{}".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            } finally {if(process.isAlive())process.destroyForcibly();}
        }
    }
    static String completion() {
        return """
                {"contractVersion":"file-parse-tool/v1","identity":{
                  "invocationCode":"flow-call:fixture","owner":{"ownerKind":"PRODUCTION_STAGE","scope":{"tenantId":"7","sourceAppId":"10"},"requestId":"100","owningStage":"EXTRACT"},
                  "flowRunId":"200","nodeId":"201","attemptId":"202","nodeAttempt":1,"ownerGeneration":"0","flowGeneration":"1",
                  "parentJobId":"900","jobId":"901","jobAttempt":1,"executionWindowNo":1,"stageReceiptId":"500","rootSupervisionGeneration":null,"rootSupervisionAttempt":null,
                  "toolCode":"remote.fixture","toolVersion":"1","toolDigest":"HASH","inputDigest":"HASH",
                  "nativeReference":{"kind":"MANAGED_FUNCTION_INVOCATION","id":"300","use":"DISPATCH","slot":"tool:1","targetBindingDigest":"HASH"},
                  "issuedAt":"2026-10-31T10:00:00Z","deadline":"2026-10-31T10:01:00Z"},
                  "result":{"value":{"value":"ok"},"failure":null},
                  "outputs":[{"slotCode":"result-json","artifact":{"fileCode":"reserved-result","artifactRole":"EXTRACTED_JSON","contentType":"application/json","sizeBytes":"2","checksumSha256":"HASH"}}]}
                """.replace("HASH","a".repeat(64));
    }
}
