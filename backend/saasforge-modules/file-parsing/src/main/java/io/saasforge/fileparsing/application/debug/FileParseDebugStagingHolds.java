package io.saasforge.fileparsing.application.debug;

import io.saasforge.fileparsing.core.debug.FileParseDebugStaging;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionResourceScope;
import io.saasforge.retention.port.RetentionHoldLookup;
import java.time.Instant;
import java.util.Set;

/** One Hold interpretation for cleanup and native File mutation guards. */
public final class FileParseDebugStagingHolds {
    private FileParseDebugStagingHolds() { }
    public static boolean held(RetentionHoldLookup holds,FileParseDebugStaging value,Instant now,io.saasforge.fileparsing.port.FileParseDebugStagingRepository staging) {
        var context=new RetentionCleanupContext(value.scope().tenantId(),value.scope().sourceAppId(),null,now,now,false,RetentionResourceScope.APP);
        return !holds.heldResourceIds(context,"file-internal-upload",Set.copyOf(staging.sourceFileIds(value.scope(),value.sourceRequestIds())),now).isEmpty()
                || value.runId()!=null && !holds.heldResourceIds(context,FileParseDebugRetentionService.RUN_TARGET,Set.of(value.runId()),now).isEmpty()
                || !holds.heldResourceIds(context,"file-parse-debug-case",Set.of(value.caseId()),now).isEmpty()
                || !holds.heldResourceIds(context,FileParseDebugRetentionService.EXPECTED_TARGET,Set.of(value.revisionId()),now).isEmpty()
                || !holds.heldResourceIds(context,FileParseDebugStagingService.TARGET_CODE,Set.of(value.id()),now).isEmpty()
                || !holds.heldResourceIds(context,"file-internal-upload",Set.of(value.fileId()),now).isEmpty()
                || !holds.heldResourceIds(context,"file-parse-request",Set.copyOf(value.sourceRequestIds()),now).isEmpty();
    }
}
