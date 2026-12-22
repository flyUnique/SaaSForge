package io.saasforge.pdf.adapter.pdf;

import io.saasforge.pdf.port.PdfFormFillPort;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm;
import org.apache.pdfbox.pdmodel.interactive.form.PDField;
import org.apache.pdfbox.pdmodel.interactive.form.PDVariableText;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Objects;

public class PdfBoxFormFillAdapter implements PdfFormFillPort {

    private static final Logger log = LoggerFactory.getLogger(PdfBoxFormFillAdapter.class);
    private static final COSName APPEARANCE_FONT_NAME = COSName.getPDFName("SaaSForgeAppearance");
    private static final String DEFAULT_APPEARANCE = "/SaaSForgeAppearance 0 Tf 0 g";

    private final boolean strictUnknownFields;
    private final String appearanceFontPath;

    public PdfBoxFormFillAdapter() {
        this(false, null);
    }

    public PdfBoxFormFillAdapter(boolean strictUnknownFields) {
        this(strictUnknownFields, null);
    }

    public PdfBoxFormFillAdapter(boolean strictUnknownFields, String appearanceFontPath) {
        this.strictUnknownFields = strictUnknownFields;
        this.appearanceFontPath = appearanceFontPath;
    }

    @Override
    public byte[] fill(byte[] templatePdf, Map<String, String> fields) {
        Objects.requireNonNull(templatePdf, "templatePdf must not be null");
        Objects.requireNonNull(fields, "fields must not be null");
        try (PDDocument document = Loader.loadPDF(templatePdf)) {
            PDAcroForm acroForm = document.getDocumentCatalog().getAcroForm();
            if (acroForm == null) {
                throw new IllegalArgumentException("PDF template has no AcroForm");
            }
            prepareTextAppearance(document, acroForm);
            acroForm.setNeedAppearances(false);
            for (Map.Entry<String, String> entry : fields.entrySet()) {
                String fieldName = entry.getKey();
                if (fieldName == null || fieldName.isBlank()) {
                    continue;
                }
                PDField field = acroForm.getField(fieldName);
                if (field == null) {
                    if (strictUnknownFields) {
                        throw new IllegalArgumentException("unknown AcroForm field: " + fieldName);
                    }
                    log.warn("unknown AcroForm field skipped: {}", fieldName);
                    continue;
                }
                String value = entry.getValue() == null ? "" : entry.getValue();
                if (field instanceof PDVariableText variableText) {
                    variableText.setDefaultAppearance(DEFAULT_APPEARANCE);
                }
                field.setValue(value);
            }
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            document.save(output);
            return output.toByteArray();
        } catch (IOException ex) {
            throw new IllegalStateException("failed to fill AcroForm PDF", ex);
        }
    }

    private void prepareTextAppearance(PDDocument document, PDAcroForm acroForm) throws IOException {
        PDResources resources = acroForm.getDefaultResources();
        if (resources == null) {
            resources = new PDResources();
            acroForm.setDefaultResources(resources);
        }
        resources.put(APPEARANCE_FONT_NAME, loadAppearanceFont(document));
    }

    private PDFont loadAppearanceFont(PDDocument document) throws IOException {
        if (appearanceFontPath == null || appearanceFontPath.isBlank()) {
            return new PDType1Font(Standard14Fonts.FontName.HELVETICA);
        }
        try (InputStream font = Files.newInputStream(Path.of(appearanceFontPath))) {
            return PDType0Font.load(document, font, true);
        }
    }
}
