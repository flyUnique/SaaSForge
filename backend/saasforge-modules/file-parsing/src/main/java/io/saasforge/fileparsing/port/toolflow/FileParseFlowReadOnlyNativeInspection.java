package io.saasforge.fileparsing.port.toolflow;

import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;

/** A separate type prevents retention from invoking quota confirmation or current-owner output acceptance. */
@FunctionalInterface
public interface FileParseFlowReadOnlyNativeInspection {
    NativeCallOutcome readOnly(FileParseFlowRecoveryRepository.Candidate candidate, FileParseFlowRecoveryRepository.NativePreparation preparation);
}
