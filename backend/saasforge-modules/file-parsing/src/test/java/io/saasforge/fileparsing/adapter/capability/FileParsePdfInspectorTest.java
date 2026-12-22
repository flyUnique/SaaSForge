package io.saasforge.fileparsing.adapter.capability;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParsePdfInspectorTest {

    private final FileParsePdfInspector inspector = new FileParsePdfInspector();

    @Test
    void detectsPdfPageCount() {
        assertThat(inspector.inspect(pdfBytes(1), new FileParsePdfInspector.Policy(3)).pageCount()).isEqualTo(1);
    }

    @Test
    void acceptsPermissionEncryptedPdfWhenEmptyUserPasswordCanOpenIt() {
        assertThat(inspector.inspect(encryptedPdfBytes(""), new FileParsePdfInspector.Policy(3)).pageCount())
                .isEqualTo(1);
    }

    @Test
    void rejectsEncryptedPdfWhenUserPasswordIsRequired() {
        assertThatThrownBy(() -> inspector.inspect(encryptedPdfBytes("user"), new FileParsePdfInspector.Policy(3)))
                .isInstanceOf(FileParseInputRejectedException.class)
                .hasMessageContaining("FILE_PARSE_PDF_ENCRYPTED");
    }

    @Test
    void rejectsDamagedPdf() {
        assertThatThrownBy(() -> inspector.inspect("%PDF-1.7\nbroken".getBytes(), new FileParsePdfInspector.Policy(3)))
                .isInstanceOf(FileParseInputRejectedException.class)
                .hasMessageContaining("FILE_PARSE_PDF_DAMAGED");
    }

    @Test
    void rejectsPdfOverPageLimit() {
        assertThatThrownBy(() -> inspector.inspect(pdfBytes(2), new FileParsePdfInspector.Policy(1)))
                .isInstanceOf(FileParseInputRejectedException.class)
                .hasMessageContaining("FILE_PARSE_PDF_PAGE_LIMIT_EXCEEDED");
    }

    static byte[] pdfBytes(int pages) {
        try (PDDocument document = new PDDocument()) {
            for (int i = 0; i < pages; i++) {
                document.addPage(new PDPage());
            }
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            document.save(output);
            return output.toByteArray();
        } catch (IOException exception) {
            throw new AssertionError(exception);
        }
    }

    static byte[] encryptedPdfBytes(String userPassword) {
        try (PDDocument document = Loader.loadPDF(pdfBytes(1))) {
            AccessPermission permissions = new AccessPermission();
            StandardProtectionPolicy policy = new StandardProtectionPolicy("owner", userPassword, permissions);
            policy.setEncryptionKeyLength(128);
            document.protect(policy);
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            document.save(output);
            return output.toByteArray();
        } catch (IOException exception) {
            throw new AssertionError(exception);
        }
    }
}
