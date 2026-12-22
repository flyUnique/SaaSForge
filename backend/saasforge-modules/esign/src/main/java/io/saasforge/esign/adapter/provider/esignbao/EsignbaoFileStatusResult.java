package io.saasforge.esign.adapter.provider.esignbao;

public record EsignbaoFileStatusResult(
        String providerFileId,
        int fileStatus,
        String fileDownloadUrl,
        Integer fileTotalPageCount
) {

    public boolean pdfReady() {
        return fileStatus == 5;
    }

    public boolean uploadReady() {
        return fileStatus == 2;
    }

    public boolean failed() {
        return fileStatus == 3 || fileStatus == 9 || fileStatus == 12;
    }

    @Override
    public String toString() {
        return "EsignbaoFileStatusResult[fileStatus=" + fileStatus
                + ", fileTotalPageCount=" + fileTotalPageCount + "]";
    }
}
