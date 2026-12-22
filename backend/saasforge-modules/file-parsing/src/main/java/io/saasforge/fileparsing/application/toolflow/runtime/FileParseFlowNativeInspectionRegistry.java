package io.saasforge.fileparsing.application.toolflow.runtime;

import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowNativeInspectionPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseOwnedNativeInspection;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public final class FileParseFlowNativeInspectionRegistry implements FileParseFlowNativeInspectionPort, io.saasforge.fileparsing.port.toolflow.FileParseFlowReadOnlyNativeInspection {
    private final Map<String,FileParseOwnedNativeInspection> inspectors;
    public FileParseFlowNativeInspectionRegistry(Collection<FileParseOwnedNativeInspection> values) {
        var entries=new LinkedHashMap<String,FileParseOwnedNativeInspection>();
        for(var inspector:values)if(entries.putIfAbsent(Objects.requireNonNull(inspector.nativeKind()),inspector)!=null)
            throw new IllegalArgumentException("duplicate native ledger inspector");
        inspectors=Map.copyOf(entries);
    }
    @Override public NativeCallOutcome inspect(FileParseFlowRecoveryRepository.Candidate candidate,FileParseFlowRecoveryRepository.NativePreparation preparation) {
        var inspector=inspectors.get(preparation.reference().kind());
        return inspector==null?new NativeCallOutcome.Unknown(preparation.reference(),"NATIVE_INSPECTION_UNAVAILABLE"):inspector.inspect(candidate,preparation);
    }
    public boolean hasDerivedInput(String nativeKind) {
        var inspector=inspectors.get(nativeKind);
        return inspector!=null && inspector.inputBinding()==FileParseOwnedNativeInspection.InputBinding.OWNED_DERIVATION;
    }
    @Override public NativeCallOutcome readOnly(FileParseFlowRecoveryRepository.Candidate candidate,FileParseFlowRecoveryRepository.NativePreparation preparation) {
        var inspector=inspectors.get(preparation.reference().kind());
        return inspector==null?new NativeCallOutcome.Unknown(preparation.reference(),"NATIVE_INSPECTION_UNAVAILABLE"):inspector.readOnly(candidate,preparation);
    }
}
