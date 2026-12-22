package io.saasforge.fileparsing.adapter.file;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.file.application.InternalFileExecutionContext;
import io.saasforge.fileparsing.core.stage.FileParseStorageProof;
import io.saasforge.security.AppContext;

/** File's bounded code token retains a stable reference to the actual persisted execution origin. */
public final class FileParseNativeFileExecution {
    private FileParseNativeFileExecution() { }
    public static InternalFileExecutionContext of(AppContext app, String executionReference, FileParseStorageProof proof,
            String fileCode, String artifactRole, FileParseStorageProof.Access access) {
        return of(app, executionReference, proof, fileCode, artifactRole, access, null);
    }

    public static InternalFileExecutionContext of(AppContext app, String executionReference, FileParseStorageProof proof,
            String fileCode, String artifactRole, FileParseStorageProof.Access access, Long artifactId) {
        return proof == null ? of(app, executionReference)
                : new InternalFileExecutionContext(app, proof.reference(),
                        new FileParseStorageProof.Use(proof, fileCode, artifactRole, access, artifactId));
    }

    public static InternalFileExecutionContext of(AppContext app,String executionReference) {
        if (executionReference==null || executionReference.isBlank() || executionReference.length()>1024)
            throw new IllegalArgumentException("FILE_PARSE_EXECUTION_ORIGIN_REQUIRED");
        String token=executionReference.matches("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}")?executionReference
                :"file-parse-origin:"+Sha256Digests.framed("execution-reference",executionReference);
        return new InternalFileExecutionContext(app,token);
    }
}
