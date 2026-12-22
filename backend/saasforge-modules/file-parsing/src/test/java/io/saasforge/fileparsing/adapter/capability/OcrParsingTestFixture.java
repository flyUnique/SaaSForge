package io.saasforge.fileparsing.adapter.capability;

import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.InternalFileProcessingUrl;
import io.saasforge.fileparsing.core.stage.FileParseArtifactRelationWrite;
import io.saasforge.fileparsing.core.stage.FileParseArtifactWrite;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageWorkspaceView;
import io.saasforge.fileparsing.core.stage.FileParseWorkspaceWriter;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.StoreFileParseArtifactCommand;
import io.saasforge.fileparsing.port.StoredFileParseArtifact;
import io.saasforge.ocr.application.OcrExecutionProfileRegistry;
import io.saasforge.ocr.application.OcrProviderRegistry;
import io.saasforge.ocr.application.SynchronousOcrRecognitionService;
import io.saasforge.ocr.domain.OcrLayout;
import io.saasforge.ocr.domain.OcrNativeEvidence;
import io.saasforge.ocr.domain.OcrProviderResult;
import io.saasforge.ocr.port.OcrProvider;
import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import io.saasforge.fileparsing.port.FileParseArtifactContent;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public final class OcrParsingTestFixture {
    public final ObjectMapper mapper = new JsonMapper();
    public final FileApplicationService files = mock(FileApplicationService.class);
    public final FileParseArtifactPort port = mock(FileParseArtifactPort.class);
    public final FileParseWorkspaceWriter writer = mock(FileParseWorkspaceWriter.class);
    public final FileParseStageWorkspaceView workspace = mock(FileParseStageWorkspaceView.class);
    public final AppContextResolver apps = id -> new AppContext(id, "app-" + id, "App", 0L);
    public final List<FileParseArtifact> artifacts = new ArrayList<>();
    public final Map<String, FileParseArtifactContent> contents = new LinkedHashMap<>();
    public final List<StoreFileParseArtifactCommand> stored = new ArrayList<>();
    public final List<FileParseArtifactRelationWrite> relations = new ArrayList<>();
    public final List<OcrProvider.OcrProviderRequest> requests = java.util.Collections.synchronizedList(new ArrayList<>());
    public final OcrExecutionProfileRegistry profiles = new OcrExecutionProfileRegistry(List.of(
            new OcrExecutionProfileRegistry.RegisteredProfile(1L, "profile", "1", "test", Map.of(), true),
            new OcrExecutionProfileRegistry.RegisteredProfile(2L, "profile", "1", "other", Map.of(), true)));
    public OcrLayout layout;
    public boolean nativeEvidenceAvailable = true;
    public String nativeEvidencePayload = "{\"native\":{\"a\":\"Label\",\"b\":\"value\"}}";
    public final SynchronousOcrRecognitionService service;
    private long sequence = 500;
    public static final Instant NOW = Instant.parse("2026-10-26T00:00:00Z");

    public OcrParsingTestFixture() {
        artifacts.add(page(100L, 1L, 0, 100, 100, Map.of()));
        when(workspace.artifacts()).thenAnswer(invocation -> List.copyOf(artifacts));
        when(workspace.sourceEvidenceArtifacts()).thenAnswer(invocation -> List.copyOf(artifacts));
        when(workspace.inputItems()).thenReturn(List.of());
        when(workspace.groups()).thenReturn(List.of());
        when(workspace.groupItems()).thenReturn(List.of());
        when(files.createInternalProcessingUrl(any(), any())).thenReturn(new InternalFileProcessingUrl(
                URI.create("https://files.example.test/private?signature=secret"), "page.png", "image/png", NOW.plusSeconds(60)));
        when(port.storeArtifact(any())).thenAnswer(invocation -> {
            StoreFileParseArtifactCommand c = invocation.getArgument(0);
            stored.add(c);
            String file = "stored-" + stored.size();
            String hash = FileParseContentDigests.sha256Hex(c.bytes());
            contents.put(file, new FileParseArtifactContent(file, "raw.json", "application/json", c.bytes().length, hash, c.bytes()));
            return new StoredFileParseArtifact(file, "raw.json", "application/json", c.bytes().length, hash);
        });
        when(port.readContent(any())).thenAnswer(invocation -> contents.get(
                ((io.saasforge.fileparsing.port.ReadFileParseArtifactContentCommand) invocation.getArgument(0)).fileCode()));
        when(writer.addArtifact(any())).thenAnswer(invocation -> {
            FileParseArtifactWrite c = invocation.getArgument(0);
            FileParseArtifact result = new FileParseArtifact(++sequence, c.tenantId(), c.sourceAppId(), c.requestId(), c.inputItemId(),
                    c.stageReceiptId(), c.artifactRole(), c.fileCode(), c.contentType(), c.sizeBytes(), c.checksumSha256(),
                    c.pageIndex(), c.pageLabel(), c.width(), c.height(), c.groupable(), c.restricted(), c.safeSummary(),
                    c.producedByType(), c.producedById(), c.producedByRef(), NOW);
            artifacts.add(result);
            return result;
        });
        when(writer.addArtifactRelation(any())).thenAnswer(invocation -> { relations.add(invocation.getArgument(0)); return null; });
        OcrProvider provider = new OcrProvider() {
            @Override public String providerCode() { return "test"; }
            @Override public OcrProviderResult recognize(OcrProviderRequest request) {
                requests.add(request);
                return new OcrProviderResult("request", "document", List.of(), List.of(), List.of(), List.of(), layout,
                        nativeEvidenceAvailable ? new OcrNativeEvidence("test", "1", "general-text", nativeEvidencePayload) : null);
            }
        };
        service = new SynchronousOcrRecognitionService(new OcrProviderRegistry(List.of(provider), "test"), profiles);
    }

    public DocumentOcrExtractProcessor ocr() {
        return new DocumentOcrExtractProcessor(service, mapper, files, apps, port, profiles)
                .withResourceRelations(new io.saasforge.fileparsing.support.RecordedArtifactRelations(relations));
    }

    public FileParseProcessorContext context(FileParseStageCode stage, Map<String, Object> parameters) {
        return new FileParseProcessorContext(7L, 1L, 301L, stage, Map.of("extractedCandidate", Map.of("forged", true)),
                parameters, workspace, writer, 701L);
    }

    public static FileParseArtifact page(Long id, Long appId, int index, int width, int height, Map<String, Object> summary) {
        return new FileParseArtifact(id, 7L, appId, 301L, 90L, 700L, FileParseArtifactRole.PREPROCESS_PAGE,
                "page-" + id, "image/png", 100, "checksum", index, "page", width, height, true, false,
                summary, "SYSTEM", null, "test", NOW);
    }
}
