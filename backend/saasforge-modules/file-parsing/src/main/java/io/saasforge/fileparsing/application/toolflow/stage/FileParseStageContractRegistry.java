package io.saasforge.fileparsing.application.toolflow.stage;

import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.port.toolflow.FileParseStageContract;
import java.util.Collection;
import java.util.EnumMap;
import java.util.Map;

public final class FileParseStageContractRegistry {
    private final Map<FileParseStageCode, FileParseStageContract> contracts;
    public FileParseStageContractRegistry(Collection<? extends FileParseStageContract> supplied) {
        var indexed = new EnumMap<FileParseStageCode, FileParseStageContract>(FileParseStageCode.class);
        for (var contract : supplied) {
            if (indexed.putIfAbsent(contract.stageCode(), contract) != null)
                throw new IllegalArgumentException("duplicate StageContract: " + contract.stageCode());
        }
        contracts = Map.copyOf(indexed);
    }
    public FileParseStageContract require(FileParseStageCode stage) {
        var contract = contracts.get(stage);
        if (contract == null) throw new IllegalArgumentException("StageContract unavailable: " + stage);
        return contract;
    }
    public Collection<FileParseStageContract> all() { return contracts.values(); }
}
