package io.saasforge.im.core;

import java.util.List;

public record ImContent(List<Part> parts) {
    public ImContent {
        parts = List.copyOf(parts);
        ImRules.require(!parts.isEmpty() && parts.size() <= 32, "IM_INVALID_CONTENT");
    }
    public static ImContent text(String text) {
        return new ImContent(List.of(new Part(ImMessageKind.TEXT, text, null, null, null, null, null, null)));
    }
    public record Part(ImMessageKind kind, String text, String fileCode, Long fileId,
                       String bizType, String bizId, Long referenceId, String filename) {
        public Part {
            java.util.Objects.requireNonNull(kind);
            switch (kind) {
                case TEXT -> ImRules.text(text, 32000);
                case ATTACHMENT -> {
                    ImRules.text(fileCode, 128); ImRules.text(bizType, 128); ImRules.text(bizId, 128);
                    ImRules.text(filename, 255);
                    if (fileId != null) { ImRules.id(fileId); }
                }
                case CITATION, ACTION -> ImRules.id(referenceId);
            }
            ImRules.require(kind == ImMessageKind.TEXT || text == null, "IM_INVALID_CONTENT");
            ImRules.require(kind == ImMessageKind.ATTACHMENT || (fileCode == null && fileId == null
                    && bizType == null && bizId == null && filename == null), "IM_INVALID_CONTENT");
            ImRules.require(kind == ImMessageKind.CITATION || kind == ImMessageKind.ACTION || referenceId == null,
                    "IM_INVALID_CONTENT");
        }
    }
}
