package io.saasforge.reporting.domain.definition;

/** Two disjoint column ranges sharing one vertical template footprint. */
public record ReportPairedRegion(String pairKey, String leftRegionKey, String rightRegionKey) {
    public ReportPairedRegion {
        ReportDefinitionContract.requireKey(pairKey, "pairKey");
        ReportDefinitionContract.requireKey(leftRegionKey, "leftRegionKey");
        ReportDefinitionContract.requireKey(rightRegionKey, "rightRegionKey");
        if (leftRegionKey.equals(rightRegionKey)) throw new IllegalArgumentException("paired regions must be distinct");
    }
}
