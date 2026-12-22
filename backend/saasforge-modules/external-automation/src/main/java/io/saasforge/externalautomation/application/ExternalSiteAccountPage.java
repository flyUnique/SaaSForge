package io.saasforge.externalautomation.application;

import java.util.List;

public record ExternalSiteAccountPage(List<ExternalSiteAccountView> records, long total) {
    public ExternalSiteAccountPage {
        records = List.copyOf(records);
    }
}
