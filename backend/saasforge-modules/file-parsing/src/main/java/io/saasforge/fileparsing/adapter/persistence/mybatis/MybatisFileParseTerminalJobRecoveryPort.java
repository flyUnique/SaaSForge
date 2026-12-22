package io.saasforge.fileparsing.adapter.persistence.mybatis;

import io.saasforge.fileparsing.core.delivery.FileParseTerminalJobReference;
import io.saasforge.fileparsing.port.FileParseTerminalJobRecoveryPort;

import java.util.List;
import java.util.Objects;

public final class MybatisFileParseTerminalJobRecoveryPort implements FileParseTerminalJobRecoveryPort {
    private final FileParseTerminalJobRecoveryMapper mapper;

    public MybatisFileParseTerminalJobRecoveryPort(FileParseTerminalJobRecoveryMapper mapper) {
        this.mapper = Objects.requireNonNull(mapper);
    }
    @Override
    public List<FileParseTerminalJobReference> findPending(Long afterRequestId, int limit) {
        if (afterRequestId == null || afterRequestId < 0 || limit < 1) {
            throw new IllegalArgumentException("invalid terminal recovery scan bounds");
        }
        return List.copyOf(mapper.findPending(afterRequestId, Math.min(500, limit)));
    }
}
