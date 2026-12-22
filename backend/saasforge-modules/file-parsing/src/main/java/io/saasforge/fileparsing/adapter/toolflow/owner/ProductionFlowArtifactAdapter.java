package io.saasforge.fileparsing.adapter.toolflow.owner;

import io.saasforge.fileparsing.core.stage.FileParseWorkspaceWriter;
import io.saasforge.fileparsing.core.toolflow.proof.AcceptedArtifactRef;
import io.saasforge.fileparsing.core.toolflow.proof.PreparedNativeArtifact;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowArtifactAuthorityPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPreprocessRepository;
import io.saasforge.fileparsing.application.preprocess.FileParsePreprocessPublication;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.port.ReadFileParseArtifactContentCommand;
import io.saasforge.fileparsing.port.StoredFileParseArtifact;
import io.saasforge.common.crypto.Sha256Digests;
import java.util.Objects;
import java.util.Set;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import javax.imageio.ImageIO;

/** Production publication uses current child authority and an existing owned native File fact. */
public final class ProductionFlowArtifactAdapter {
    private final FileParseFlowArtifactAuthorityPort authority;
    private final FileParseFlowPreprocessRepository nativeResults;
    private final FileParseArtifactRepository artifacts;
    private final FileParseArtifactPort files;
    private final FileParseWorkspaceWriter workspace;
    public ProductionFlowArtifactAdapter(FileParseFlowArtifactAuthorityPort authority,FileParseFlowPreprocessRepository nativeResults,
            FileParseArtifactRepository artifacts,FileParseArtifactPort files,FileParseWorkspaceWriter workspace) {
        this.authority=Objects.requireNonNull(authority);this.nativeResults=Objects.requireNonNull(nativeResults);this.artifacts=Objects.requireNonNull(artifacts);
        this.files=Objects.requireNonNull(files);this.workspace=Objects.requireNonNull(workspace);
    }
    public AcceptedArtifactRef publish(FileParseFlowNodeLease lease,PreparedNativeArtifact prepared) {
        var current=authority.requireCurrent(lease);var scope=current.scope();
        var fact=nativeResults.find(scope,prepared.nativeReference().id()).orElseThrow(() -> new IllegalStateException("FLOW_NATIVE_PREPROCESS_NOT_FOUND"));
        require(Objects.equals(fact.returnedArtifact(),prepared) && fact.producer().equals(lease.node()),"FLOW_NATIVE_RETURN_NOT_VERIFIED");
        source(scope,prepared);
        // Existing File access/binding checks and all byte/image I/O finish before the publication transaction.
        var content=files.readContent(new ReadFileParseArtifactContentCommand(scope.tenantId(),scope.sourceAppId(),scope.requestId(),prepared.fileCode(),
                prepared.outputRole(),"PREPROCESS_VERIFY",Set.of(prepared.contentType())));
        require(content!=null && prepared.fileCode().equals(content.fileCode()) && prepared.contentType().equals(content.contentType())
                && prepared.sizeBytes()==content.sizeBytes() && prepared.checksumSha256().equals(content.checksumSha256()),"FLOW_NATIVE_STORED_FILE_CHANGED");
        byte[] bytes=content.bytes();require(bytes.length==prepared.sizeBytes() && Sha256Digests.bytes(bytes).equals(prepared.checksumSha256()),"FLOW_NATIVE_STORED_BYTES_CHANGED");
        if(prepared.contentType().startsWith("image/"))verifyImage(bytes,prepared,fact.budget().maximumOutputPixels());
        var result=nativeResults.publish(lease,prepared,(context,canonical) -> FileParsePreprocessPublication.publishFlow(workspace,context,canonical.unit(),
                source(context.scope(),canonical.returnedArtifact()),new StoredFileParseArtifact(prepared.fileCode(),prepared.safeFilename(),prepared.contentType(),prepared.sizeBytes(),prepared.checksumSha256()),
                prepared.geometry(),prepared.metadata()));
        var artifact=result.artifact();
        return new AcceptedArtifactRef(lease.node().run(),AcceptedArtifactRef.ReferenceKind.PRODUCTION_ARTIFACT,artifact.artifactId(),prepared.nativeReference(),prepared.nativePlanDigest(),
                artifact.artifactRole(),artifact.fileCode(),artifact.contentType(),artifact.sizeBytes(),artifact.checksumSha256(),artifact.pageIndex(),result.geometry());
    }
    private FileParseArtifact source(io.saasforge.fileparsing.core.flow.FileParseExecutionScope scope,PreparedNativeArtifact prepared) {
        var source=artifacts.findById(scope.tenantId(),scope.sourceAppId(),scope.requestId(),prepared.sourceArtifactId())
                .orElseThrow(() -> new IllegalStateException("FLOW_PREPROCESS_SOURCE_MISSING"));
        require(source.checksumSha256().equals(prepared.sourceDigest()),"FLOW_PREPROCESS_SOURCE_CHANGED");return source;
    }
    private static void verifyImage(byte[] bytes,PreparedNativeArtifact prepared,long maximumPixels) {
        try(var stream=ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers=ImageIO.getImageReaders(stream);require(readers.hasNext(),"FLOW_NATIVE_IMAGE_INVALID");var reader=readers.next();
            try {
                reader.setInput(stream,true,true);int width=reader.getWidth(0),height=reader.getHeight(0);
                require(width>0 && height>0 && Math.multiplyExact((long)width,height)<=maximumPixels,"FLOW_PREPROCESS_PIXEL_BUDGET");
                if(prepared.geometry()!=null)require(prepared.geometry().outputWidth()==width && prepared.geometry().outputHeight()==height,"FLOW_NATIVE_ACTUAL_GEOMETRY_CHANGED");
            } finally {reader.dispose();}
        } catch(IOException invalid) {throw new IllegalStateException("FLOW_NATIVE_IMAGE_INVALID",invalid);}
    }
    private static void require(boolean valid,String code) {if(!valid)throw new IllegalStateException(code);}
}
