package io.saasforge.fileparsing.application.request;

/**
 * Controls how prepared submission items become file parse requests.
 *
 * <p>The saasforge only supplies grouping mechanics. Business applications choose the mode.</p>
 */
public enum FileParseBatchRequestGroupingMode {
    PER_ITEM,
    AGGREGATE_IMAGES
}
