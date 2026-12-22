package io.saasforge.ledger.autoconfigure;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("saasforge.ledger")
public class LedgerProperties {

    private int maximumRows = 10000;
    private int maximumBytes = 8 * 1024 * 1024;
    private int retentionHours = 24;
    public int getMaximumRows() { return maximumRows; }
    public void setMaximumRows(int value) { maximumRows = value; }
    public int getMaximumBytes() { return maximumBytes; }
    public void setMaximumBytes(int value) { maximumBytes = value; }
    public int getRetentionHours() { return retentionHours; }
    public void setRetentionHours(int value) { retentionHours = value; }
}
