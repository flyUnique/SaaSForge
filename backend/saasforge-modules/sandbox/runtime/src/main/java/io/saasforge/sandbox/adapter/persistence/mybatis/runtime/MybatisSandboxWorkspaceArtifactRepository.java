package io.saasforge.sandbox.adapter.persistence.mybatis.runtime;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.saasforge.sandbox.adapter.file.SandboxFileArchiveProof;
import io.saasforge.sandbox.adapter.file.SandboxFileInlineInputProof;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxWorkspaceArtifactRepository;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath;

import java.util.Objects;
import java.util.Optional;

public final class MybatisSandboxWorkspaceArtifactRepository implements SandboxWorkspaceArtifactRepository {

    private final SandboxWorkspaceArtifactMapper mapper;
    private final SandboxWorkspaceArtifactEntityConverter converter;

    public MybatisSandboxWorkspaceArtifactRepository(
            SandboxWorkspaceArtifactMapper mapper,
            SandboxWorkspaceArtifactEntityConverter converter
    ) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
    }

    @Override
    public void insert(SandboxWorkspaceArtifactRecord artifact) {
        mapper.insert(converter.toEntity(Objects.requireNonNull(artifact, "artifact must not be null")));
    }

    @Override
    public Optional<SandboxWorkspaceArtifactRecord> findById(SandboxRuntimeScope scope, Long id) {
        SandboxRuntimeScope requiredScope = Objects.requireNonNull(scope, "scope must not be null");
        return Optional.ofNullable(mapper.selectOne(Wrappers.query(new SandboxWorkspaceArtifactEntity())
                        .eq("tenant_id", requiredScope.tenantId())
                        .eq("source_app_id", requiredScope.sourceAppId())
                        .eq("id", requirePositive(id, "id"))))
                .map(converter::toRecord);
    }

    @Override
    public Optional<SandboxWorkspaceArtifactRecord> findOutput(SandboxRuntimeScope scope, Long sandboxId,
            Long operationId, SandboxWorkspacePath path) {
        return findTransfer(scope, sandboxId, operationId, path, SandboxFileArchiveProof.ROLE);
    }

    @Override
    public Optional<SandboxWorkspaceArtifactRecord> findInput(SandboxRuntimeScope scope, Long sandboxId,
            Long operationId, SandboxWorkspacePath path) {
        return findTransfer(scope, sandboxId, operationId, path, SandboxFileInlineInputProof.ROLE);
    }

    private Optional<SandboxWorkspaceArtifactRecord> findTransfer(SandboxRuntimeScope scope, Long sandboxId,
            Long operationId, SandboxWorkspacePath path, String role) {
        return Optional.ofNullable(mapper.selectOne(Wrappers.query(new SandboxWorkspaceArtifactEntity())
                        .eq("tenant_id", scope.tenantId())
                        .eq("source_app_id", scope.sourceAppId())
                        .eq("sandbox_id", sandboxId)
                        .eq("operation_id", operationId)
                        .eq("role", role)
                        .eq("workspace_path", path.value())
                        .last("limit 2")))
                .map(converter::toRecord);
    }

    private static Long requirePositive(Long value, String name) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }
}
