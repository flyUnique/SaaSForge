package io.saasforge.fileparsing.adapter.file;

import io.saasforge.file.application.FileAccessAction;
import io.saasforge.file.application.FileValidationException;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileBinding;
import io.saasforge.file.port.FileMutationGuard;
import io.saasforge.fileparsing.application.debug.FileParseDebugStagingHolds;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope;
import io.saasforge.fileparsing.port.FileParseDebugStagingRepository;
import io.saasforge.retention.port.RetentionHoldLookup;
import java.time.Clock;
import java.util.Objects;

/** Fresh Hold protection after native File/binding locks, without granting read permission. */
public final class FileParseDebugStagingHoldGuard implements FileMutationGuard {
    private final FileParseDebugStagingRepository staging;
    private final RetentionHoldLookup holds;
    private final Clock clock;
    public FileParseDebugStagingHoldGuard(FileParseDebugStagingRepository staging,RetentionHoldLookup holds,Clock clock) {
        this.staging=Objects.requireNonNull(staging); this.holds=Objects.requireNonNull(holds); this.clock=Objects.requireNonNull(clock);
    }
    @Override public void requireMutable(FileAsset asset,FileBinding binding,FileAccessAction action) {
        if(action!=FileAccessAction.DELETE && action!=FileAccessAction.REPLACE) return;
        require(asset,binding,false);
    }
    @Override public void requireUnbind(FileAsset asset,FileBinding binding) { require(asset,binding,true); }
    private void require(FileAsset asset,FileBinding binding,boolean unbind) {
        if(binding==null) return;
        staging.find(new Scope(asset.tenantId(),binding.sourceAppId()),asset.fileCode(),false).ifPresent(value -> {
            if(unbind && !binding.matchesRole(value.bizType(),value.bizId(),value.bizRole())) return;
            if(FileParseDebugStagingHolds.held(holds,value,clock.instant(),staging)) throw new FileValidationException("DEBUG_STAGING_HELD");
        });
    }
}
