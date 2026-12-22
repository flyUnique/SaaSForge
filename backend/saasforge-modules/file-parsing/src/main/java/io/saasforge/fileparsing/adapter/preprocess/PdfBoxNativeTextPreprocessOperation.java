package io.saasforge.fileparsing.adapter.preprocess;

import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessIdentity;
import io.saasforge.fileparsing.core.transform.FileParseImplementationDigests;
import io.saasforge.fileparsing.port.FileParsePreprocessOperation;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/** The optional native-text artifact shares the same durable publication boundary as pages. */
public final class PdfBoxNativeTextPreprocessOperation implements FileParsePreprocessOperation {
    public static FileParsePreprocessIdentity descriptor() {
        return new FileParsePreprocessIdentity("pdfbox.native-text", "1-pdfbox-" + org.apache.pdfbox.util.Version.getVersion(),
                FileParseImplementationDigests.of(PdfBoxNativeTextPreprocessOperation.class, PDFTextStripper.class, Loader.class));
    }
    @Override public FileParsePreprocessIdentity identity() { return descriptor(); }
    @Override public Output execute(Input input, Map<String, Object> parameters) {
        PreprocessParameters.keys(parameters,"maxPages");
        int maximumPages=(int)PreprocessParameters.number(parameters,"maxPages",10000,10000);
        if (!"application/pdf".equals(input.contentType()) || input.bytes().length > 67108864)
            throw failure(FileParsePreprocessFailure.Kind.SOURCE, "FILE_PARSE_PDF_INPUT_INVALID", null);
        try (var document = Loader.loadPDF(input.bytes())) {
            if(document.getNumberOfPages()>maximumPages)
                throw failure(FileParsePreprocessFailure.Kind.BUDGET,"FILE_PARSE_NATIVE_TEXT_PAGE_LIMIT",null);
            if (document.isEncrypted() && !document.getCurrentAccessPermission().canExtractContent())
                throw failure(FileParsePreprocessFailure.Kind.AUTHORIZATION, "FILE_PARSE_PDF_ENCRYPTED", null);
            var stripper=new PDFTextStripper();
            if(input.pageIndex()!=null) {
                if(input.pageIndex()<0 || input.pageIndex()>=document.getNumberOfPages())throw failure(FileParsePreprocessFailure.Kind.SOURCE,"FILE_PARSE_PDF_PAGE_INVALID",null);
                stripper.setStartPage(input.pageIndex()+1);stripper.setEndPage(input.pageIndex()+1);
            }
            String text = stripper.getText(document).trim();
            byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
            if (bytes.length > 67108864) throw failure(FileParsePreprocessFailure.Kind.BUDGET, "FILE_PARSE_NATIVE_TEXT_SIZE", null);
            // A blank observation is a successful native inspection; the Flow can select OCR by its explicit length.
            if(bytes.length==0)bytes=new byte[]{'\n'};
            return new Output(bytes, "text/plain", null, Map.of("textLength", text.length(),"emptyNativeText",text.isEmpty(),
                    "sourceDocumentPageCount",document.getNumberOfPages()));
        } catch (org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException error) {
            throw failure(FileParsePreprocessFailure.Kind.AUTHORIZATION, "FILE_PARSE_PDF_ENCRYPTED", error);
        } catch (IOException error) { throw failure(FileParsePreprocessFailure.Kind.CONTENT, "FILE_PARSE_NATIVE_TEXT_FAILED", error); }
    }
    private static FileParsePreprocessFailure failure(FileParsePreprocessFailure.Kind kind, String code, Throwable cause) {
        return new FileParsePreprocessFailure(kind, code, cause);
    }
}
