package io.saasforge.bi.application.export;

import io.saasforge.bi.domain.version.BiContractSupport;

public record BiExportFileReference(String fileCode, String bizType, String bizId) {

    public BiExportFileReference {
        BiContractSupport.requireText(fileCode, "fileCode");
        BiContractSupport.requireText(bizType, "bizType");
        BiContractSupport.requireText(bizId, "bizId");
    }
}
