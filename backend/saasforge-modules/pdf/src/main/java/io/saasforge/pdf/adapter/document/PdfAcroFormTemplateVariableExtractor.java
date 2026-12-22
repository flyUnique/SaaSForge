package io.saasforge.pdf.adapter.document;

import io.saasforge.document.domain.DocumentTemplateType;
import io.saasforge.document.port.DocumentTemplateVariableExtractor;
import java.io.IOException;
import java.util.List;
import java.util.Objects;
import java.util.TreeSet;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.interactive.form.PDTerminalField;

/** Reads actual writable terminal fields from the same native form format used by the PDF renderer. */
public final class PdfAcroFormTemplateVariableExtractor implements DocumentTemplateVariableExtractor {
    @Override public boolean supports(DocumentTemplateType templateType) { return templateType==DocumentTemplateType.PDF_ACROFORM; }
    @Override public List<String> extract(byte[] bytes) {
        Objects.requireNonNull(bytes);
        if (bytes.length==0 || bytes.length>16*1024*1024) throw new IllegalArgumentException("Invalid PDF template size");
        try(var document=Loader.loadPDF(bytes)) {
            var form=document.getDocumentCatalog().getAcroForm();
            if (form==null) throw new IllegalArgumentException("PDF template has no AcroForm");
            var fields=new TreeSet<String>();
            for(var field:form.getFieldTree()) {
                if (field instanceof PDTerminalField && !field.isReadOnly()) {
                    var name=field.getFullyQualifiedName();
                    if (name==null || name.isBlank() || !fields.add(name)) throw new IllegalArgumentException("Invalid or duplicate native PDF field");
                }
            }
            return List.copyOf(fields);
        } catch(IOException invalid) { throw new IllegalArgumentException("Invalid PDF template",invalid); }
    }
}
