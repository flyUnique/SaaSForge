package io.saasforge.reporting.adapter.file;

import io.saasforge.file.port.InternalArtifactBindingPolicy;
import java.util.Set;

public final class ReportInternalArtifactBindingPolicy implements InternalArtifactBindingPolicy {
    @Override public String bizType() { return FileModuleReportFileAdapter.BIZ_TYPE; }
    @Override public Set<String> creatableRoles() { return Set.of("PAYLOAD", "EXPORT_XLSX", "EXPORT_PDF", "EXPORT_PNG"); }
    @Override public Set<String> deletableRoles() { return Set.of(); }
}
