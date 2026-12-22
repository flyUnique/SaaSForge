package io.saasforge.bi.application.common;

public final class BiPermissionCodes {

    public static final String DATASET_READ = "bi:dataset:read";
    public static final String DATASET_WRITE = "bi:dataset:write";
    public static final String DATASET_PUBLISH = "bi:dataset:publish";

    public static final String SEMANTIC_READ = "bi:semantic:read";
    public static final String SEMANTIC_WRITE = "bi:semantic:write";
    public static final String SEMANTIC_PUBLISH = "bi:semantic:publish";

    public static final String CHART_READ = "bi:chart:read";
    public static final String CHART_WRITE = "bi:chart:write";
    public static final String CHART_PUBLISH = "bi:chart:publish";

    public static final String DASHBOARD_VIEW = "bi:dashboard:view";
    public static final String DASHBOARD_READ = "bi:dashboard:read";
    public static final String DASHBOARD_WRITE = "bi:dashboard:write";
    public static final String DASHBOARD_PUBLISH = "bi:dashboard:publish";
    public static final String DASHBOARD_EXPORT = "bi:dashboard:export";

    private BiPermissionCodes() {
    }
}
