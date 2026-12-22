package io.saasforge.fileparsing.adapter.file;

import io.saasforge.file.application.FileAccessAction;
import io.saasforge.file.application.FileValidationException;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileBinding;
import io.saasforge.file.port.FileMutationGuard;
import io.saasforge.fileparsing.application.tooldebug.ToolDebugRetentionService;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords.FileState;
import io.saasforge.fileparsing.port.tooldebug.ToolDebugRepository;

/** Checked under native File/binding locks. Owner publication and retention use the same locks. */
public final class ToolDebugFileMutationGuard implements FileMutationGuard {
    private final ToolDebugRepository repository;
    private final java.util.function.Supplier<ToolDebugRetentionService> retention;
    public ToolDebugFileMutationGuard(ToolDebugRepository repository,java.util.function.Supplier<ToolDebugRetentionService> retention){this.repository=repository;this.retention=retention;}
    @Override public void requireMutable(FileAsset asset,FileBinding binding,FileAccessAction action){if(action==FileAccessAction.DELETE||action==FileAccessAction.REPLACE)require(asset,binding,false);}
    @Override public void requireUnbind(FileAsset asset,FileBinding binding){require(asset,binding,true);}
    private void require(FileAsset asset,FileBinding binding,boolean unbind){if(binding==null)return;repository.stagingByFile(asset.tenantId(),binding.sourceAppId(),asset.fileId()).ifPresent(file->{
        var expected=ToolDebugFileAdapter.binding(file);if(unbind&&!binding.matchesRole(expected.bizType(),expected.bizId(),expected.bizRole()))return;
        if(retention.get().held(file)||file.state()!=FileState.DELETING)throw new FileValidationException("TOOL_DEBUG_FILE_RETAINED");
    });}
}
