package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessContext;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessPlan;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessResult;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessUnit;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

public interface FileParsePreprocessUnitRepository {
    record Output(Long outputId, Long tenantId, Long sourceAppId, Long requestId, Long unitId, Long artifactId,
            String role, int outputOrder, String checksumSha256, String executionRef, Instant createdAt) { }
    default void verifyPublishedResult(FileParseExecutionScope scope,FileParsePreprocessPlan plan,FileParsePreprocessResult result,String executionRef) {
        throw new UnsupportedOperationException("exact native publication verification unavailable");
    }
    default Optional<FileParsePreprocessUnit> findByOutputArtifactId(FileParseExecutionScope scope, Long artifactId) {
        throw new UnsupportedOperationException("exact preprocessing source verification unavailable");
    }
    default List<Output> findOutputs(FileParseExecutionScope scope, Long unitId) {
        throw new UnsupportedOperationException("preprocessing output references unavailable");
    }
    List<FileParsePreprocessUnit> freezeBatch(FileParsePreprocessContext context, List<FileParsePreprocessPlan> plans, Instant now);
    Optional<FileParsePreprocessUnit> claim(FileParsePreprocessContext context, String unitCode, Instant now, Instant leaseUntil);
    /** Checks owning request + receipt + exact lease before publishing; publication and success commit atomically. */
    FileParsePreprocessResult complete(FileParsePreprocessUnit lease, Supplier<FileParsePreprocessResult> publication, Instant now);
    boolean fail(FileParsePreprocessUnit lease, io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure failure, Instant now);
    boolean defer(FileParsePreprocessUnit lease, String reason, Instant nextRunAt, Instant now);
    Optional<FileParsePreprocessUnit> findByUnitCode(FileParseExecutionScope scope, String unitCode);
    List<FileParsePreprocessUnit> findByRequest(FileParseExecutionScope scope);
}
