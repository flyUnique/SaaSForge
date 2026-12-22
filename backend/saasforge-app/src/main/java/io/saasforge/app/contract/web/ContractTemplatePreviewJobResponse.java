package io.saasforge.app.contract.web;

import io.saasforge.contract.application.ContractTemplatePreviewJobView;

import java.time.Instant;
import java.util.List;

public record ContractTemplatePreviewJobResponse(
        Long jobId,
        String previewId,
        ContractTemplatePreviewJobView.Status status,
        String fileCode,
        String pdfChecksum,
        Integer pageCount,
        List<Page> pages,
        List<KeywordMatch> keywordMatches,
        List<ResolvedField> resolvedFields,
        String inputHash,
        String errorCode,
        Instant expiresAt
) {

    static ContractTemplatePreviewJobResponse from(ContractTemplatePreviewJobView view) {
        return new ContractTemplatePreviewJobResponse(
                view.jobId(),
                view.previewId(),
                view.status(),
                view.fileCode(),
                view.pdfChecksum(),
                view.pageCount(),
                view.pages().stream().map(Page::from).toList(),
                view.keywordMatches().stream().map(KeywordMatch::from).toList(),
                view.resolvedFields().stream().map(ResolvedField::from).toList(),
                view.inputHash(),
                view.errorCode(),
                view.expiresAt()
        );
    }

    public record Reference(Long jobId) {
    }

    public record Page(int pageNo, String width, String height, int rotation) {
        static Page from(ContractTemplatePreviewJobView.PageView view) {
            return new Page(view.pageNo(), view.width(), view.height(), view.rotation());
        }
    }

    public record KeywordMatch(String fieldKey, int occurrence, int pageNo, String x, String y) {
        static KeywordMatch from(ContractTemplatePreviewJobView.KeywordMatchView view) {
            return new KeywordMatch(view.fieldKey(), view.occurrence(), view.pageNo(), view.x(), view.y());
        }
    }

    public record ResolvedField(
            String fieldKey,
            String positionType,
            int pageNo,
            String x,
            String y,
            String width,
            String height
    ) {
        static ResolvedField from(ContractTemplatePreviewJobView.ResolvedFieldView view) {
            return new ResolvedField(
                    view.fieldKey(),
                    view.positionType(),
                    view.pageNo(),
                    view.x(),
                    view.y(),
                    view.width(),
                    view.height()
            );
        }
    }
}
