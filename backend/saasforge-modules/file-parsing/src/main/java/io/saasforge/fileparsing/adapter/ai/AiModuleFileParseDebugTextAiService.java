package io.saasforge.fileparsing.adapter.ai;

import io.saasforge.ai.application.ExecuteGovernedModelTurnCommand;
import io.saasforge.ai.application.GovernedModelTurnResult;
import io.saasforge.ai.application.GovernedModelTurnService;
import io.saasforge.ai.port.AiOutputValidator;
import io.saasforge.ai.port.AiToolChoiceMode;
import io.saasforge.fileparsing.application.debug.FileParseDebugExecution;
import io.saasforge.fileparsing.application.debug.FileParseDebugExecutionOwner;
import io.saasforge.fileparsing.application.debug.FileParseDebugSourceService;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.debug.FileParseDebugAiDependencies;
import io.saasforge.fileparsing.core.debug.FileParseDebugPlan;
import io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource;
import io.saasforge.fileparsing.core.stage.FileParseStageExecutionException;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import tools.jackson.databind.ObjectMapper;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import static io.saasforge.fileparsing.core.debug.FileParseDebugAiDependencies.invalid;

/** Text-only debug boundary. Reads the actual pinned source; never accepts caller-supplied document text or image stand-ins. */
public final class AiModuleFileParseDebugTextAiService {
    private final AiModuleFileParseDebugAiDependencies dependencies;
    private final FileParseDebugExecutionOwner owners;
    private final FileParseDebugSourceService sources;
    private final GovernedModelTurnService turns;
    private final FileParseResourceCalls resources;
    private final FileParseAiPromptRenderer renderer;
    private final ObjectMapper json;
    public AiModuleFileParseDebugTextAiService(AiModuleFileParseDebugAiDependencies dependencies,FileParseDebugExecutionOwner owners,
            FileParseDebugSourceService sources,GovernedModelTurnService turns,FileParseResourceCalls resources,AiOutputValidator validator,ObjectMapper json) {
        this.dependencies=Objects.requireNonNull(dependencies); this.owners=Objects.requireNonNull(owners); this.sources=Objects.requireNonNull(sources);
        this.turns=Objects.requireNonNull(turns); this.resources=Objects.requireNonNull(resources); this.json=io.saasforge.common.json.JsonContractSupport.strictCopy(json);
        this.renderer=new FileParseAiPromptRenderer(json,Objects.requireNonNull(validator));
    }
    /** Half-open UTF-16 offsets into one verified NATIVE_TEXT, or ordered OCR textBlocks joined with newlines. */
    public record TextSelection(Long artifactId,int start,int end) {
        public TextSelection { if (artifactId==null || artifactId<1 || start<0 || end<=start) throw invalid(); }
    }
    public GovernedModelTurnResult executeDebugText(SecurityContext context,FileParseVerifiedDebugSource source,TextSelection text,
            FileParseDebugExecution execution,FileParseDebugPlan.Selection selection) {
        var owned=owners.requireProvider(execution,selection);
        var proof=FileParseDebugAiDependencies.parse(owned.plan().evaluationDefinition());
        var accepted=dependencies.require(execution,selection,owners,proof.generationPolicy().structuredTextUseCaseCode());
        if (!execution.scope().sourceAppId().equals(context.appId()) || !execution.scope().tenantId().equals(context.tenantId())
                || context.actor().actorType()!=PrincipalType.SYS_USER || !accepted.run().requestedBy().equals(context.actor().actorId())
                || !execution.scope().equals(source.scope()) || !accepted.plan().sourceRequestId().equals(source.selection().sourceRequestId())
                || !accepted.plan().sourceDigest().equals(source.sourceDigest()) || !accepted.plan().artifactIds().contains(text.artifactId())) throw invalid();
        owners.requireSourceArtifacts(execution,selection,source.selection().sourceRequestId(),accepted.plan().artifactIds());
        String document=read(context,source,text,execution,accepted.plan(),proof.generationPolicy().maximumTextChars());
        var template=accepted.dependency().template();
        var messages=renderer.render(template,Map.of("documentText",document));
        String identity="file-parse-debug-text:v1:"+CanonicalJson.sha256Hex(json.valueToTree(Map.of(
                "run",execution.runId(),"case",execution.runCaseId(),"side",selection.side(),"plan",selection.planDigest(),"source",source.sourceDigest(),
                "textSelection",text,"documentDigest",CanonicalJson.sha256Hex(json.valueToTree(document)),"aiDependencies",proof.digest())));
        var command=new ExecuteGovernedModelTurnCommand(context,accepted.dependency().binding().profile().code(),messages,
                json.readTree(template.outputJsonSchema()),List.of(),AiToolChoiceMode.NONE,template.temperature().doubleValue(),template.maxOutputTokens(),
                "FILE_PARSE_DEBUG_RUN",execution.runId().toString(),identity,Duration.ofMillis(proof.generationPolicy().requestTimeoutMillis()));
        var dispatch=dependencies.dispatch(execution,selection,owners,resources,accepted,identity,() -> {
            owners.requireSourceArtifacts(execution,selection,source.selection().sourceRequestId(),accepted.plan().artifactIds());
            if (!document.equals(read(context,source,text,execution,accepted.plan(),proof.generationPolicy().maximumTextChars()))) throw invalid();
        });
        // Empty verified-media positions are a valid text-only request, retaining no-reclaim UNKNOWN semantics.
        var result=turns.executeWithVerifiedMedia(command,List.of(),(c,id,url) -> { throw invalid(); },dispatch);
        if (result.status()!=GovernedModelTurnResult.Status.FINAL)
            throw new FileParseStageExecutionException(result.safeErrorCode(),result.retryable(),result.retryAt());
        return result;
    }
    private String read(SecurityContext current,FileParseVerifiedDebugSource source,TextSelection selection,
            FileParseDebugExecution execution,FileParseDebugPlan plan,int maximumChars) {
        var artifact=source.artifacts().stream().filter(value -> value.artifactId().equals(selection.artifactId())).findFirst().orElseThrow(FileParseDebugAiDependencies::invalid);
        if (artifact.artifactRole()!=FileParseArtifactRole.NATIVE_TEXT && artifact.artifactRole()!=FileParseArtifactRole.OCR_RAW) throw invalid();
        var content=sources.readExecution(execution.scope(),current.actor().actorId(),execution.executionReference(),source,List.of(plan.target()),selection.artifactId());
        String text;
        if (artifact.artifactRole()==FileParseArtifactRole.OCR_RAW) {
            var result=json.readValue(content.bytes(),io.saasforge.ocr.domain.OcrProviderResult.class);
            text=result.textBlocks().stream().map(io.saasforge.ocr.domain.OcrTextBlock::text).filter(Objects::nonNull)
                    .filter(value -> !value.isBlank()).collect(java.util.stream.Collectors.joining("\n"));
        } else {
            try { text=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(content.bytes())).toString(); }
            catch (CharacterCodingException malformed) { throw invalid(); }
        }
        if (selection.end()>text.length() || selection.end()-selection.start()>maximumChars
                || selection.start()>0 && Character.isLowSurrogate(text.charAt(selection.start()))
                || selection.end()<text.length() && Character.isLowSurrogate(text.charAt(selection.end()))) throw invalid();
        return text.substring(selection.start(),selection.end());
    }
}
