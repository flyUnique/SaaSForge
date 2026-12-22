package io.saasforge.pdf;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "saasforge.pdf")
public class PdfProperties {

    private boolean strictUnknownFields = false;

    private String appearanceFontPath;

    public boolean isStrictUnknownFields() {
        return strictUnknownFields;
    }

    public void setStrictUnknownFields(boolean strictUnknownFields) {
        this.strictUnknownFields = strictUnknownFields;
    }

    public String getAppearanceFontPath() {
        return appearanceFontPath;
    }

    public void setAppearanceFontPath(String appearanceFontPath) {
        this.appearanceFontPath = appearanceFontPath;
    }
}
