package io.saasforge.pdf.adapter.pdf;

import io.saasforge.pdf.port.PdfDocumentInspectionPort;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSFloat;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSNumber;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

public class PdfBoxDocumentInspectionAdapter implements PdfDocumentInspectionPort {

    @Override
    public PdfDocumentMetadata inspect(byte[] pdfBytes) {
        Objects.requireNonNull(pdfBytes, "pdfBytes must not be null");
        if (pdfBytes.length == 0) {
            throw new IllegalArgumentException("PDF bytes must not be empty");
        }

        byte[] documentBytes = Arrays.copyOf(pdfBytes, pdfBytes.length);
        try (PDDocument document = Loader.loadPDF(documentBytes)) {
            if (document.isEncrypted()) {
                throw new IllegalArgumentException("encrypted PDF is not supported");
            }
            if (document.getNumberOfPages() == 0) {
                throw new IllegalArgumentException("PDF document must contain at least one page");
            }

            List<PdfPageMetadata> pages = new ArrayList<>(document.getNumberOfPages());
            for (int pageIndex = 0; pageIndex < document.getNumberOfPages(); pageIndex++) {
                PDPage page = document.getPage(pageIndex);
                PDRectangle cropBox = validCropBox(page);
                pages.add(new PdfPageMetadata(
                        pageIndex + 1,
                        pointValue(cropBox.getWidth()),
                        pointValue(cropBox.getHeight()),
                        normalizedRotation(inheritableItem(page, COSName.ROTATE))
                ));
            }
            return new PdfDocumentMetadata(document.getNumberOfPages(), pages);
        } catch (InvalidPasswordException ex) {
            throw new IllegalArgumentException("encrypted PDF is not supported", ex);
        } catch (IOException ex) {
            throw new IllegalArgumentException("failed to inspect PDF document", ex);
        }
    }

    private static BigDecimal pointValue(float value) {
        if (!Float.isFinite(value) || value <= 0) {
            throw invalidGeometry();
        }
        return new BigDecimal(Float.toString(value));
    }

    private static PDRectangle validCropBox(PDPage page) {
        COSBase rawCropBox = inheritableItem(page, COSName.CROP_BOX);
        COSBase rawGeometry = rawCropBox == null ? inheritableItem(page, COSName.MEDIA_BOX) : rawCropBox;
        validateRectangle(rawGeometry);
        try {
            PDRectangle cropBox = page.getCropBox();
            if (cropBox == null) {
                throw invalidGeometry();
            }
            pointValue(cropBox.getWidth());
            pointValue(cropBox.getHeight());
            return cropBox;
        } catch (IllegalArgumentException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw invalidGeometry(ex);
        }
    }

    private static void validateRectangle(COSBase rawGeometry) {
        if (!(rawGeometry instanceof COSArray rectangle) || rectangle.size() != 4) {
            throw invalidGeometry();
        }
        float lowerLeftX = finiteCoordinate(rectangle.get(0));
        float lowerLeftY = finiteCoordinate(rectangle.get(1));
        float upperRightX = finiteCoordinate(rectangle.get(2));
        float upperRightY = finiteCoordinate(rectangle.get(3));
        if (!(upperRightX > lowerLeftX) || !(upperRightY > lowerLeftY)) {
            throw invalidGeometry();
        }
    }

    private static float finiteCoordinate(COSBase value) {
        if (!(value instanceof COSNumber number) || !Float.isFinite(number.floatValue())) {
            throw invalidGeometry();
        }
        return number.floatValue();
    }

    private static int normalizedRotation(COSBase rawRotation) {
        if (rawRotation == null) {
            return 0;
        }
        if (!(rawRotation instanceof COSNumber number)) {
            throw invalidRotation();
        }

        long rotation = rotationValue(number);
        if (rotation < Integer.MIN_VALUE || rotation > Integer.MAX_VALUE) {
            throw invalidRotation();
        }
        int normalizedInput = (int) rotation;
        if (normalizedInput % 90 != 0) {
            throw invalidRotation();
        }
        return Math.floorMod(normalizedInput, 360);
    }

    private static long rotationValue(COSNumber number) {
        if (number instanceof COSInteger integer) {
            if (!integer.isValid()) {
                throw invalidRotation();
            }
            return integer.longValue();
        }
        if (number instanceof COSFloat decimal) {
            float value = decimal.floatValue();
            if (!Float.isFinite(value) || value != Math.rint(value)) {
                throw invalidRotation();
            }
            return (long) value;
        }
        throw invalidRotation();
    }

    private static COSBase inheritableItem(PDPage page, COSName name) {
        COSDictionary dictionary = page.getCOSObject();
        while (dictionary != null) {
            COSBase value = dictionary.getDictionaryObject(name);
            if (value != null) {
                return value;
            }
            COSBase parent = dictionary.getDictionaryObject(COSName.PARENT);
            dictionary = parent instanceof COSDictionary parentDictionary ? parentDictionary : null;
        }
        return null;
    }

    private static IllegalArgumentException invalidGeometry() {
        return new IllegalArgumentException("PDF page geometry must be finite and positive");
    }

    private static IllegalArgumentException invalidGeometry(Throwable cause) {
        return new IllegalArgumentException("PDF page geometry must be finite and positive", cause);
    }

    private static IllegalArgumentException invalidRotation() {
        return new IllegalArgumentException("PDF page rotation must be a finite integral right angle");
    }

}
