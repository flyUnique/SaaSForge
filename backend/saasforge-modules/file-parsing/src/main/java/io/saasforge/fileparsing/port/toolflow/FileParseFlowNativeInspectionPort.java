package io.saasforge.fileparsing.port.toolflow;

import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;

/** Owned native metadata inspection only: verify exact scope/input/binding, never dispatch or query a supplier. */
@FunctionalInterface
public interface FileParseFlowNativeInspectionPort {
    NativeCallOutcome inspect(FileParseFlowRecoveryRepository.Candidate candidate,FileParseFlowRecoveryRepository.NativePreparation preparation);
}
