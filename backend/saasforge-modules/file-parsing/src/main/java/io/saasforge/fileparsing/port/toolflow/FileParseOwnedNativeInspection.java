package io.saasforge.fileparsing.port.toolflow;

/** One owned ledger, composed by exact native kind; never a supplier reconciliation or dispatch API. */
public interface FileParseOwnedNativeInspection {
    enum InputBinding { TOOL_INPUT, OWNED_DERIVATION }
    String nativeKind();
    /** OWNED_DERIVATION must verify the original Tool input and derived digest in its immutable native snapshot. */
    default InputBinding inputBinding() { return InputBinding.TOOL_INPUT; }
    io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome inspect(
            FileParseFlowRecoveryRepository.Candidate candidate,FileParseFlowRecoveryRepository.NativePreparation preparation);
    /** Retained proof read: no dispatch, quota confirmation, lease renewal, or other mutation. */
    io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome readOnly(
            FileParseFlowRecoveryRepository.Candidate candidate,FileParseFlowRecoveryRepository.NativePreparation preparation);
}
