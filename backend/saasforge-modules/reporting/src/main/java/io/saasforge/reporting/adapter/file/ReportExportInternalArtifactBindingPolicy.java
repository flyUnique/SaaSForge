package io.saasforge.reporting.adapter.file;

import io.saasforge.file.port.InternalArtifactBindingPolicy;
import java.util.Set;

public final class ReportExportInternalArtifactBindingPolicy implements InternalArtifactBindingPolicy {
    public static final String BIZ_TYPE = "REPORT_EXPORT";
    @Override public String bizType() { return BIZ_TYPE; }
    @Override public Set<String> creatableRoles() { return Set.of("EXPORT_XLSX", "EXPORT_PDF", "EXPORT_PNG"); }
    @Override public Set<String> deletableRoles() { return Set.of(); }
}
