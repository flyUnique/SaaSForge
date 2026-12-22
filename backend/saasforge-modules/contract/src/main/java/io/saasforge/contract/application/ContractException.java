package io.saasforge.contract.application;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

public final class ContractException extends ApplicationException {

    public ContractException(ErrorType errorType, String errorCode, String message) {
        super(errorType, errorCode, message);
    }

    public ContractException(ErrorType errorType, String errorCode, String message, Throwable cause) {
        super(errorType, errorCode, message, cause);
    }

    public static ContractException signingIdentityNotFound() {
        return new ContractException(
                ErrorType.NOT_FOUND,
                "CONTRACT_SIGNING_IDENTITY_NOT_FOUND",
                "contract signing identity not found"
        );
    }

    public static ContractException invalidSigningIdentity(String message) {
        return new ContractException(
                ErrorType.BAD_REQUEST,
                "CONTRACT_SIGNING_IDENTITY_INVALID",
                message
        );
    }

    public static ContractException signingIdentityConflict() {
        return new ContractException(
                ErrorType.CONFLICT,
                "CONTRACT_SIGNING_IDENTITY_CONFLICT",
                "contract signing identity conflicts with an existing record"
        );
    }

    public static ContractException signingIdentityVersionConflict() {
        return new ContractException(
                ErrorType.CONFLICT,
                "CONTRACT_SIGNING_IDENTITY_VERSION_CONFLICT",
                "contract signing identity version conflict"
        );
    }

    public static ContractException signingAuthorizationOverlap() {
        return new ContractException(
                ErrorType.CONFLICT,
                "CONTRACT_SIGNING_AUTHORIZATION_OVERLAP",
                "contract signing authorization effective range overlaps"
        );
    }

    public static ContractException templateNotFound() {
        return new ContractException(ErrorType.NOT_FOUND, "CONTRACT_TEMPLATE_NOT_FOUND", "contract template not found");
    }

    public static ContractException templateConflict() {
        return new ContractException(ErrorType.CONFLICT, "CONTRACT_TEMPLATE_CONFLICT", "contract template conflicts");
    }

    public static ContractException templateVersionConflict() {
        return new ContractException(
                ErrorType.CONFLICT,
                "CONTRACT_TEMPLATE_VERSION_CONFLICT",
                "contract template version conflict"
        );
    }

    public static ContractException templateVersionImmutable() {
        return new ContractException(
                ErrorType.CONFLICT,
                "CONTRACT_TEMPLATE_VERSION_IMMUTABLE",
                "contract template version is immutable"
        );
    }

    public static ContractException templateHistoryRetained() {
        return new ContractException(ErrorType.CONFLICT, "CONTRACT_TEMPLATE_HISTORY_RETAINED", "Contract template has retained publication or installation history");
    }

    public static ContractException templateInUse() {
        return new ContractException(
                ErrorType.CONFLICT,
                "CONTRACT_TEMPLATE_IN_USE",
                "contract template is already used by contract instances"
        );
    }

    public static ContractException templateSchemaInvalid(String message, Throwable cause) {
        return new ContractException(ErrorType.BAD_REQUEST, "CONTRACT_TEMPLATE_SCHEMA_INVALID", message, cause);
    }

    public static ContractException templateSchemaInvalid(String message) {
        return new ContractException(ErrorType.BAD_REQUEST, "CONTRACT_TEMPLATE_SCHEMA_INVALID", message);
    }

    public static ContractException templateValidationFailed() {
        return new ContractException(
                ErrorType.BAD_REQUEST,
                "CONTRACT_TEMPLATE_VALIDATION_FAILED",
                "contract template version validation failed"
        );
    }

    public static ContractException signingSelectionInvalid(String message) {
        return new ContractException(ErrorType.BAD_REQUEST, "CONTRACT_SIGNING_SELECTION_INVALID", message);
    }

    public static ContractException instanceNotFound() {
        return new ContractException(ErrorType.NOT_FOUND, "CONTRACT_INSTANCE_NOT_FOUND", "contract instance not found");
    }

    public static ContractException instanceConflict(String message) {
        return new ContractException(ErrorType.CONFLICT, "CONTRACT_INSTANCE_CONFLICT", message);
    }

    public static ContractException instanceInvalid(String message) {
        return new ContractException(ErrorType.BAD_REQUEST, "CONTRACT_INSTANCE_INVALID", message);
    }

    public static final String PDF_CONVERSION_RESULT_UNKNOWN = "CONTRACT_PDF_CONVERSION_RESULT_UNKNOWN";

    public static ContractException pdfConversionResultUnknown() {
        return new ContractException(ErrorType.CONFLICT, PDF_CONVERSION_RESULT_UNKNOWN, "contract PDF conversion provider result is unknown");
    }

    public static ContractException pdfConversionUnavailable() {
        return new ContractException(
                ErrorType.BUSINESS,
                "CONTRACT_PDF_CONVERSION_UNAVAILABLE",
                "contract PDF conversion is unavailable"
        );
    }

    public static ContractException pdfConversionFailed() {
        return new ContractException(
                ErrorType.BUSINESS,
                "CONTRACT_PDF_CONVERSION_FAILED",
                "contract PDF conversion failed"
        );
    }

    public static ContractException pdfConversionTimeout() {
        return new ContractException(
                ErrorType.BUSINESS,
                "CONTRACT_PDF_CONVERSION_TIMEOUT",
                "contract PDF conversion timed out"
        );
    }

    public static ContractException previewPdfInvalid() {
        return new ContractException(
                ErrorType.BAD_REQUEST,
                "CONTRACT_PREVIEW_PDF_INVALID",
                "contract preview PDF is invalid"
        );
    }

    public static ContractException templatePreviewStale() {
        return new ContractException(
                ErrorType.CONFLICT,
                "CONTRACT_TEMPLATE_PREVIEW_STALE",
                "contract template preview no longer matches the draft"
        );
    }

    public static ContractException templatePreviewExpired() {
        return new ContractException(
                ErrorType.CONFLICT,
                "CONTRACT_TEMPLATE_PREVIEW_EXPIRED",
                "contract template preview is unavailable or expired"
        );
    }

    public static ContractException signKeywordNotFound() {
        return new ContractException(
                ErrorType.BAD_REQUEST,
                "CONTRACT_SIGN_KEYWORD_NOT_FOUND",
                "contract sign keyword was not found"
        );
    }

    public static ContractException signKeywordAmbiguous() {
        return new ContractException(
                ErrorType.BAD_REQUEST,
                "CONTRACT_SIGN_KEYWORD_AMBIGUOUS",
                "contract sign keyword has multiple matches"
        );
    }

    public static ContractException signKeywordOccurrenceInvalid() {
        return new ContractException(
                ErrorType.BAD_REQUEST,
                "CONTRACT_SIGN_KEYWORD_OCCURRENCE_INVALID",
                "contract sign keyword occurrence is invalid"
        );
    }

    public static ContractException signFieldOutOfBounds() {
        return new ContractException(
                ErrorType.BAD_REQUEST,
                "CONTRACT_SIGN_FIELD_OUT_OF_BOUNDS",
                "contract sign field is outside the PDF page"
        );
    }
}
