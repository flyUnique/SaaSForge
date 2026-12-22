package io.saasforge.app.fileparsing.web;

public record SubmitUrlFileParseRequest(String profileCode, String bizType, String bizId, String idempotencyKey,
        String safeFilename, String sourceUrl) {
    @Override public String toString() { return "SubmitUrlFileParseRequest[profileCode=" + profileCode + ", sourceUrl=<redacted>]"; }
}
