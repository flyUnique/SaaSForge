package io.saasforge.reporting.application.common;

import java.util.Set;

public final class ReportingPermissionCodes {

    public static final String DEFINITION_READ = "report:definition:read";
    public static final String DEFINITION_WRITE = "report:definition:write";
    public static final String DEFINITION_PUBLISH = "report:definition:publish";
    public static final String EXECUTION_RUN = "report:execution:run";
    public static final String EXECUTION_READ = "report:execution:read";
    public static final String EXECUTION_CANCEL = "report:execution:cancel";
    public static final String SNAPSHOT_VIEW = "report:snapshot:view";
    public static final String SNAPSHOT_EXPORT = "report:snapshot:export";
    public static final String SNAPSHOT_SHARE = "report:snapshot:share";
    public static final String RENDERER_READ = "report:renderer:read";
    public static final String SCHEDULE_WRITE = "report:schedule:write";
    public static final String OPERATION_READ = "report:operation:read";
    public static final String OPERATION_WRITE = "report:operation:write";

    private static final Set<String> ALL = Set.of(
            DEFINITION_READ,
            DEFINITION_WRITE,
            DEFINITION_PUBLISH,
            EXECUTION_RUN,
            EXECUTION_READ,
            EXECUTION_CANCEL,
            SNAPSHOT_VIEW,
            SNAPSHOT_EXPORT,
            SNAPSHOT_SHARE,
            RENDERER_READ,
            SCHEDULE_WRITE,
            OPERATION_READ,
            OPERATION_WRITE
    );

    private ReportingPermissionCodes() {
    }

    public static Set<String> all() {
        return ALL;
    }
}
