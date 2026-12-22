package io.saasforge.dataexchange.adapter.spreadsheet.fesod;

import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetError;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetFormat;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetValidationRequest;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

public class SpreadsheetSecurityInspector {

    private static final String MACRO_ERROR = "EXCHANGE_SPREADSHEET_MACRO_NOT_ALLOWED";
    private static final String EXTERNAL_LINK_ERROR = "EXCHANGE_SPREADSHEET_EXTERNAL_LINK_NOT_ALLOWED";
    private static final String FORMULA_ERROR = "EXCHANGE_SPREADSHEET_FORMULA_NOT_ALLOWED";
    private static final String ZIP_BOMB_ERROR = "EXCHANGE_SPREADSHEET_ZIP_BOMB";
    private static final String UNSUPPORTED_FORMAT_ERROR = "EXCHANGE_SPREADSHEET_UNSUPPORTED_FORMAT";
    private static final String SHEET_ERROR = "EXCHANGE_SPREADSHEET_SHEET_MISMATCH";
    private static final String HEADER_ERROR = "EXCHANGE_SPREADSHEET_HEADER_MISMATCH";
    private static final String COLUMN_LIMIT_ERROR = "EXCHANGE_SPREADSHEET_COLUMN_LIMIT_EXCEEDED";
    private static final String TEXT_LIMIT_ERROR = "EXCHANGE_SPREADSHEET_TEXT_LIMIT_EXCEEDED";
    private static final String METADATA_MISSING_ERROR = "EXCHANGE_SPREADSHEET_METADATA_MISSING";
    private static final String METADATA_MISMATCH_ERROR = "EXCHANGE_SPREADSHEET_METADATA_MISMATCH";
    private static final String METADATA_SHEET_NAME = "_exchange_meta";
    private static final Pattern SHEET_PATTERN = Pattern.compile("<sheet\\s+([^>]*)/?>");
    private static final Pattern RELATIONSHIP_PATTERN = Pattern.compile("<Relationship\\s+([^>]*)/?>");
    private static final Pattern ATTRIBUTE_PATTERN = Pattern.compile("([A-Za-z:]+)=\"([^\"]*)\"");
    private static final Pattern ROW_PATTERN = Pattern.compile("<row\\s+([^>]*)>(.*?)</row>", Pattern.DOTALL);

    private final long maxCompressedBytes;
    private final long maxUncompressedBytes;
    private final int maxEntries;
    private final int maxTextCharacters;
    private final double minCompressionRatio;

    public SpreadsheetSecurityInspector() {
        this(100L * 1024 * 1024, 500L * 1024 * 1024, 5_000, 32_767, 0.0001d);
    }

    public SpreadsheetSecurityInspector(
            long maxCompressedBytes,
            long maxUncompressedBytes,
            int maxEntries,
            int maxTextCharacters,
            double minCompressionRatio
    ) {
        if (maxCompressedBytes < 1 || maxUncompressedBytes < 1 || maxEntries < 1 || maxTextCharacters < 1) {
            throw new IllegalArgumentException("spreadsheet security limits must be positive");
        }
        this.maxCompressedBytes = maxCompressedBytes;
        this.maxUncompressedBytes = maxUncompressedBytes;
        this.maxEntries = maxEntries;
        this.maxTextCharacters = maxTextCharacters;
        this.minCompressionRatio = minCompressionRatio;
    }

    public List<SpreadsheetError> inspect(SpreadsheetValidationRequest request) {
        List<SpreadsheetError> errors = new ArrayList<>();
        if (request.format() != SpreadsheetFormat.XLSX || !hasXlsxExtension(request)) {
            errors.add(SpreadsheetError.of(UNSUPPORTED_FORMAT_ERROR, "Only .xlsx workbooks are supported"));
            return errors;
        }
        if (!Files.isRegularFile(request.path())) {
            errors.add(SpreadsheetError.of(UNSUPPORTED_FORMAT_ERROR, "Workbook does not exist"));
            return errors;
        }
        inspectZip(request, errors);
        return List.copyOf(errors);
    }

    private void inspectZip(SpreadsheetValidationRequest request, List<SpreadsheetError> errors) {
        try {
            long compressedBytes = Files.size(request.path());
            if (compressedBytes > maxCompressedBytes) {
                addZipBomb(errors);
                return;
            }
            try (ZipFile zip = new ZipFile(request.path().toFile())) {
                ZipStats stats = new ZipStats();
                zip.stream().forEach(entry -> inspectEntry(zip, entry, stats, request, errors));
                if (stats.entries > maxEntries || stats.uncompressedBytes > maxUncompressedBytes) {
                    addZipBomb(errors);
                }
                validateWorkbookShape(zip, request, errors);
            }
        } catch (IOException ex) {
            errors.add(SpreadsheetError.of(UNSUPPORTED_FORMAT_ERROR, "Workbook cannot be opened"));
        }
    }

    private void inspectEntry(
            ZipFile zip,
            ZipEntry entry,
            ZipStats stats,
            SpreadsheetValidationRequest request,
            List<SpreadsheetError> errors
    ) {
        stats.entries++;
        long uncompressedSize = Math.max(0, entry.getSize());
        long compressedSize = Math.max(1, entry.getCompressedSize());
        stats.uncompressedBytes += uncompressedSize;
        if (uncompressedSize > 0 && ((double) compressedSize / (double) uncompressedSize) < minCompressionRatio) {
            addZipBomb(errors);
        }
        if (uncompressedSize > maxUncompressedBytes) {
            addZipBomb(errors);
            return;
        }
        String name = entry.getName().toLowerCase(Locale.ROOT);
        if (name.endsWith("vbaproject.bin")) {
            addOnce(errors, MACRO_ERROR, "Macro payloads are not allowed");
        }
        if (name.startsWith("xl/externallinks/")) {
            addOnce(errors, EXTERNAL_LINK_ERROR, "External workbook links are not allowed");
        }
        if (name.endsWith(".rels") || name.endsWith(".xml")) {
            inspectTextEntry(zip, entry, name, request, errors);
        }
    }

    private void inspectTextEntry(
            ZipFile zip,
            ZipEntry entry,
            String lowercaseName,
            SpreadsheetValidationRequest request,
            List<SpreadsheetError> errors
    ) {
        if (containsAny(zip, entry, List.of("TargetMode=\"External\"", "TargetMode='External'"))) {
            addOnce(errors, EXTERNAL_LINK_ERROR, "External workbook links are not allowed");
        }
        if (lowercaseName.equals("xl/sharedstrings.xml")) {
            SharedStringScanResult sharedStrings = scanSharedStrings(zip, entry, Set.of());
            if (sharedStrings.textLimitExceeded()) {
                addOnce(errors, TEXT_LIMIT_ERROR, "Cell text exceeds the configured safety limit");
            }
        }
        if (isWorksheet(lowercaseName)) {
            WorksheetScanResult worksheet = scanWorksheet(zip, entry, request.headerRowNumber(), request.maxColumns());
            if (worksheet.textLimitExceeded()) {
                addOnce(errors, TEXT_LIMIT_ERROR, "Cell text exceeds the configured safety limit");
            }
            if (worksheet.columnLimitExceeded()) {
                addOnce(errors, COLUMN_LIMIT_ERROR, "Worksheet exceeds the configured column limit");
            }
            if (worksheet.formulaFound()) {
                addOnce(errors, FORMULA_ERROR, "Formula cells in data worksheets are not allowed");
            }
        }
    }

    private boolean containsAny(ZipFile zip, ZipEntry entry, List<String> needles) {
        try (InputStream input = zip.getInputStream(entry)) {
            int maxNeedleLength = needles.stream().mapToInt(String::length).max().orElse(1);
            String tail = "";
            byte[] bytes = input.readNBytes(maxTextCharacters);
            while (bytes.length > 0) {
                String chunk = tail + new String(bytes, StandardCharsets.UTF_8);
                if (needles.stream().anyMatch(chunk::contains)) {
                    return true;
                }
                tail = chunk.length() <= maxNeedleLength
                        ? chunk
                        : chunk.substring(chunk.length() - maxNeedleLength + 1);
                bytes = input.readNBytes(maxTextCharacters);
            }
            return false;
        } catch (IOException ex) {
            return false;
        }
    }

    private String readTextPrefix(ZipFile zip, ZipEntry entry) {
        try (InputStream input = zip.getInputStream(entry)) {
            int prefixBytes = Math.max(maxTextCharacters, 64 * 1024);
            return new String(input.readNBytes(prefixBytes), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            return "";
        }
    }

    private String readEntryText(ZipFile zip, ZipEntry entry) {
        try (InputStream input = zip.getInputStream(entry)) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            return "";
        }
    }

    private void validateWorkbookShape(ZipFile zip, SpreadsheetValidationRequest request, List<SpreadsheetError> errors) {
        String workbookXml = readWholeOptional(zip, "xl/workbook.xml");
        List<WorkbookSheet> sheets = workbookSheets(workbookXml);
        List<WorkbookSheet> dataSheets = sheets.stream()
                .filter(sheet -> sheet.name().equals(request.sheetName()))
                .toList();
        List<WorkbookSheet> metadataSheets = sheets.stream()
                .filter(sheet -> sheet.name().equals(METADATA_SHEET_NAME))
                .toList();
        if (!workbookSheetSetAllowed(request, sheets, dataSheets, metadataSheets)) {
            addOnce(errors, SHEET_ERROR, "Workbook sheet does not match configured template");
            return;
        }
        Map<String, String> relationships = workbookRelationships(readWholeOptional(zip, "xl/_rels/workbook.xml.rels"));
        WorkbookSheet requestedSheet = dataSheets.getFirst();
        String requestedSheetEntry = relationshipTarget(relationships.get(requestedSheet.relationshipId()));
        if (requestedSheetEntry == null) {
            addOnce(errors, SHEET_ERROR, "Workbook sheet relationship is missing");
            return;
        }
        ZipEntry sheetEntry = zip.getEntry(requestedSheetEntry);
        if (sheetEntry == null) {
            addOnce(errors, SHEET_ERROR, "Workbook sheet entry is missing");
            return;
        }
        WorksheetScanResult worksheet = scanWorksheet(zip, sheetEntry, request.headerRowNumber(), request.maxColumns());
        addWorksheetScanErrors(worksheet, errors);
        if (request.expectedHeaders().isEmpty()) {
            validateMetadata(zip, request, sheets, relationships, errors);
            return;
        }
        HeaderValues header = resolveHeaderValues(zip, worksheet, request.maxColumns());
        if (header.textLimitExceeded()) {
            addOnce(errors, TEXT_LIMIT_ERROR, "Cell text exceeds the configured safety limit");
        }
        List<String> values = trimTrailingEmpty(header.values());
        if (!values.equals(request.expectedHeaders())) {
            addOnce(errors, HEADER_ERROR, "Workbook headers do not match configured template");
            return;
        }
        validateMetadata(zip, request, sheets, relationships, errors);
    }

    private void addWorksheetScanErrors(WorksheetScanResult worksheet, List<SpreadsheetError> errors) {
        if (worksheet.malformed()) {
            addOnce(errors, SHEET_ERROR, "Workbook sheet XML cannot be parsed");
        }
        if (worksheet.textLimitExceeded()) {
            addOnce(errors, TEXT_LIMIT_ERROR, "Cell text exceeds the configured safety limit");
        }
        if (worksheet.columnLimitExceeded()) {
            addOnce(errors, COLUMN_LIMIT_ERROR, "Worksheet exceeds the configured column limit");
        }
        if (worksheet.formulaFound()) {
            addOnce(errors, FORMULA_ERROR, "Formula cells in data worksheets are not allowed");
        }
    }

    private static boolean workbookSheetSetAllowed(
            SpreadsheetValidationRequest request,
            List<WorkbookSheet> sheets,
            List<WorkbookSheet> dataSheets,
            List<WorkbookSheet> metadataSheets
    ) {
        if (dataSheets.size() != 1 || dataSheets.getFirst().hidden()) {
            return false;
        }
        if (metadataSheets.size() > 1) {
            return false;
        }
        if (!metadataSheets.isEmpty() && !metadataSheets.getFirst().veryHidden()) {
            return false;
        }
        return sheets.stream().allMatch(sheet -> sheet.name().equals(request.sheetName())
                || sheet.name().equals(METADATA_SHEET_NAME));
    }

    private void validateMetadata(
            ZipFile zip,
            SpreadsheetValidationRequest request,
            List<WorkbookSheet> sheets,
            Map<String, String> relationships,
            List<SpreadsheetError> errors
    ) {
        if (!request.requireTemplateMetadata()) {
            return;
        }
        Optional<WorkbookSheet> metadataSheet = sheets.stream()
                .filter(sheet -> sheet.name().equals(METADATA_SHEET_NAME))
                .findFirst();
        if (metadataSheet.isEmpty() || !metadataSheet.orElseThrow().veryHidden()) {
            addOnce(errors, METADATA_MISSING_ERROR, "Strict template metadata sheet is missing");
            return;
        }
        String metadataEntry = relationshipTarget(relationships.get(metadataSheet.orElseThrow().relationshipId()));
        if (metadataEntry == null) {
            addOnce(errors, METADATA_MISSING_ERROR, "Strict template metadata relationship is missing");
            return;
        }
        ZipEntry metadataZipEntry = zip.getEntry(metadataEntry);
        if (metadataZipEntry == null) {
            addOnce(errors, METADATA_MISSING_ERROR, "Strict template metadata sheet is missing");
            return;
        }
        List<String> values = sheetValues(zip, metadataZipEntry);
        Map<String, String> metadata = keyValuePairs(values);
        boolean matches = Objects.equals(request.expectedTemplateCode(), metadata.get("templateCode"))
                && Objects.equals(request.expectedTemplateVersionId().toString(), metadata.get("version"))
                && Objects.equals(request.expectedContentDigest(), metadata.get("contentDigest"));
        if (!matches) {
            addOnce(errors, METADATA_MISMATCH_ERROR, "Strict template metadata does not match the published version");
        }
    }

    private String readWholeOptional(ZipFile zip, String name) {
        ZipEntry entry = zip.getEntry(name);
        if (entry == null) {
            return "";
        }
        return readEntryText(zip, entry);
    }

    private WorksheetScanResult scanWorksheet(
            ZipFile zip,
            ZipEntry entry,
            int headerRowNumber,
            int maxColumns
    ) {
        boolean formulaFound = false;
        boolean columnLimitExceeded = false;
        boolean textLimitExceeded = false;
        Map<Integer, String> headerValues = new LinkedHashMap<>();
        Map<Integer, Integer> headerSharedStringIndexes = new LinkedHashMap<>();
        try (InputStream input = zip.getInputStream(entry)) {
            XMLStreamReader reader = xmlInputFactory().createXMLStreamReader(input, StandardCharsets.UTF_8.name());
            int currentRow = -1;
            boolean inCell = false;
            boolean inText = false;
            boolean inValue = false;
            int cellColumn = 0;
            String cellType = null;
            StringBuilder cellText = new StringBuilder();
            StringBuilder cellValue = new StringBuilder();
            while (reader.hasNext()) {
                int event = reader.next();
                if (event == XMLStreamConstants.START_ELEMENT) {
                    String name = reader.getLocalName();
                    if ("row".equals(name)) {
                        currentRow = positiveInt(attribute(reader, "r")).orElse(-1);
                    } else if ("c".equals(name)) {
                        inCell = true;
                        inText = false;
                        inValue = false;
                        cellColumn = columnIndex(attribute(reader, "r"));
                        cellType = attribute(reader, "t");
                        cellText.setLength(0);
                        cellValue.setLength(0);
                        if (cellColumn > maxColumns) {
                            columnLimitExceeded = true;
                        }
                    } else if (inCell && "f".equals(name)) {
                        formulaFound = true;
                    } else if (inCell && "t".equals(name)) {
                        inText = true;
                    } else if (inCell && "v".equals(name)) {
                        inValue = true;
                    }
                } else if (event == XMLStreamConstants.CHARACTERS || event == XMLStreamConstants.CDATA) {
                    if (inCell && inText) {
                        if (appendLimited(cellText, reader.getText())) {
                            textLimitExceeded = true;
                        }
                    } else if (inCell && inValue) {
                        cellValue.append(reader.getText());
                    }
                } else if (event == XMLStreamConstants.END_ELEMENT) {
                    String name = reader.getLocalName();
                    if ("t".equals(name)) {
                        inText = false;
                    } else if ("v".equals(name)) {
                        inValue = false;
                    } else if ("c".equals(name)) {
                        if (currentRow == headerRowNumber && cellColumn > 0 && cellColumn <= maxColumns) {
                            if ("s".equals(cellType)) {
                                Optional<Integer> sharedStringIndex = positiveInt(cellValue.toString());
                                if (sharedStringIndex.isPresent()) {
                                    headerSharedStringIndexes.put(cellColumn, sharedStringIndex.orElseThrow());
                                }
                            } else if (!cellText.isEmpty()) {
                                headerValues.put(cellColumn, cellText.toString());
                            } else {
                                headerValues.put(cellColumn, cellValue.toString());
                            }
                        }
                        inCell = false;
                        inText = false;
                        inValue = false;
                    } else if ("row".equals(name)) {
                        currentRow = -1;
                    }
                }
            }
            reader.close();
            return new WorksheetScanResult(
                    formulaFound,
                    columnLimitExceeded,
                    textLimitExceeded,
                    false,
                    Map.copyOf(headerValues),
                    Map.copyOf(headerSharedStringIndexes)
            );
        } catch (IOException | XMLStreamException ex) {
            return new WorksheetScanResult(false, false, false, true, Map.of(), Map.of());
        }
    }

    private SharedStringScanResult scanSharedStrings(ZipFile zip, ZipEntry entry, Set<Integer> requestedIndexes) {
        boolean textLimitExceeded = false;
        Map<Integer, String> resolved = new LinkedHashMap<>();
        try (InputStream input = zip.getInputStream(entry)) {
            XMLStreamReader reader = xmlInputFactory().createXMLStreamReader(input, StandardCharsets.UTF_8.name());
            int index = -1;
            boolean inSharedString = false;
            boolean inText = false;
            StringBuilder value = new StringBuilder();
            while (reader.hasNext()) {
                int event = reader.next();
                if (event == XMLStreamConstants.START_ELEMENT) {
                    String name = reader.getLocalName();
                    if ("si".equals(name)) {
                        index++;
                        inSharedString = true;
                        value.setLength(0);
                    } else if (inSharedString && "t".equals(name)) {
                        inText = true;
                    }
                } else if ((event == XMLStreamConstants.CHARACTERS || event == XMLStreamConstants.CDATA) && inText) {
                    if (appendLimited(value, reader.getText())) {
                        textLimitExceeded = true;
                    }
                } else if (event == XMLStreamConstants.END_ELEMENT) {
                    String name = reader.getLocalName();
                    if ("t".equals(name)) {
                        inText = false;
                    } else if ("si".equals(name)) {
                        if (requestedIndexes.contains(index)) {
                            resolved.put(index, value.toString());
                        }
                        inSharedString = false;
                    }
                }
            }
            reader.close();
            return new SharedStringScanResult(textLimitExceeded, false, Map.copyOf(resolved));
        } catch (IOException | XMLStreamException ex) {
            return new SharedStringScanResult(false, true, Map.of());
        }
    }

    private HeaderValues resolveHeaderValues(ZipFile zip, WorksheetScanResult worksheet, int maxColumns) {
        Map<Integer, String> valuesByColumn = new LinkedHashMap<>(worksheet.headerValues());
        boolean textLimitExceeded = false;
        if (!worksheet.headerSharedStringIndexes().isEmpty()) {
            ZipEntry sharedStringsEntry = zip.getEntry("xl/sharedStrings.xml");
            if (sharedStringsEntry != null) {
                Set<Integer> indexes = Set.copyOf(worksheet.headerSharedStringIndexes().values());
                SharedStringScanResult sharedStrings = scanSharedStrings(zip, sharedStringsEntry, indexes);
                textLimitExceeded = sharedStrings.textLimitExceeded();
                worksheet.headerSharedStringIndexes().forEach((column, index) ->
                        valuesByColumn.put(column, sharedStrings.valuesByIndex().getOrDefault(index, ""))
                );
            }
        }
        List<String> values = new ArrayList<>();
        for (int column = 1; column <= maxColumns; column++) {
            values.add(valuesByColumn.getOrDefault(column, ""));
        }
        return new HeaderValues(List.copyOf(values), textLimitExceeded);
    }

    private static XMLInputFactory xmlInputFactory() {
        XMLInputFactory factory = XMLInputFactory.newFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        return factory;
    }

    private static boolean hasXlsxExtension(SpreadsheetValidationRequest request) {
        String fileName = request.path().getFileName().toString().toLowerCase(Locale.ROOT);
        return fileName.endsWith(".xlsx");
    }

    private static void addZipBomb(List<SpreadsheetError> errors) {
        addOnce(errors, ZIP_BOMB_ERROR, "Workbook ZIP package exceeds configured safety limits");
    }

    private static void addOnce(List<SpreadsheetError> errors, String code, String message) {
        boolean exists = errors.stream().anyMatch(error -> error.code().equals(code));
        if (!exists) {
            errors.add(SpreadsheetError.of(code, message));
        }
    }

    private static String escapeXml(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;");
    }

    private static List<WorkbookSheet> workbookSheets(String workbookXml) {
        List<WorkbookSheet> sheets = new ArrayList<>();
        Matcher matcher = SHEET_PATTERN.matcher(workbookXml);
        while (matcher.find()) {
            Map<String, String> attributes = attributes(matcher.group(1));
            String name = attributes.get("name");
            String relationshipId = attributes.get("r:id");
            String state = attributes.getOrDefault("state", "visible");
            if (name != null && relationshipId != null) {
                sheets.add(new WorkbookSheet(name, relationshipId, state));
            }
        }
        return List.copyOf(sheets);
    }

    private static Map<String, String> workbookRelationships(String relationshipsXml) {
        Map<String, String> relationships = new LinkedHashMap<>();
        Matcher matcher = RELATIONSHIP_PATTERN.matcher(relationshipsXml);
        while (matcher.find()) {
            Map<String, String> attributes = attributes(matcher.group(1));
            String id = attributes.get("Id");
            String target = attributes.get("Target");
            if (id != null && target != null) {
                relationships.put(id, target);
            }
        }
        return Map.copyOf(relationships);
    }

    private static Map<String, String> attributes(String xmlAttributes) {
        Map<String, String> attributes = new LinkedHashMap<>();
        Matcher matcher = ATTRIBUTE_PATTERN.matcher(xmlAttributes);
        while (matcher.find()) {
            attributes.put(matcher.group(1), unescapeXml(matcher.group(2)));
        }
        return attributes;
    }

    private static String relationshipTarget(String target) {
        if (target == null || target.isBlank()) {
            return null;
        }
        if (target.startsWith("/")) {
            return target.substring(1);
        }
        if (target.startsWith("xl/")) {
            return target;
        }
        return "xl/" + target;
    }

    private List<String> sheetValues(ZipFile zip, ZipEntry entry) {
        List<CellValueReference> cells = new ArrayList<>();
        List<Integer> sharedStringIndexes = new ArrayList<>();
        try (InputStream input = zip.getInputStream(entry)) {
            XMLStreamReader reader = xmlInputFactory().createXMLStreamReader(input, StandardCharsets.UTF_8.name());
            boolean inCell = false;
            boolean inText = false;
            boolean inValue = false;
            String cellType = null;
            StringBuilder cellText = new StringBuilder();
            StringBuilder cellValue = new StringBuilder();
            while (reader.hasNext()) {
                int event = reader.next();
                if (event == XMLStreamConstants.START_ELEMENT) {
                    String name = reader.getLocalName();
                    if ("c".equals(name)) {
                        inCell = true;
                        inText = false;
                        inValue = false;
                        cellType = attribute(reader, "t");
                        cellText.setLength(0);
                        cellValue.setLength(0);
                    } else if (inCell && "t".equals(name)) {
                        inText = true;
                    } else if (inCell && "v".equals(name)) {
                        inValue = true;
                    }
                } else if (event == XMLStreamConstants.CHARACTERS || event == XMLStreamConstants.CDATA) {
                    if (inCell && inText) {
                        appendLimited(cellText, reader.getText());
                    } else if (inCell && inValue) {
                        cellValue.append(reader.getText());
                    }
                } else if (event == XMLStreamConstants.END_ELEMENT) {
                    String name = reader.getLocalName();
                    if ("t".equals(name)) {
                        inText = false;
                    } else if ("v".equals(name)) {
                        inValue = false;
                    } else if ("c".equals(name)) {
                        if ("s".equals(cellType)) {
                            Optional<Integer> sharedStringIndex = positiveInt(cellValue.toString());
                            if (sharedStringIndex.isPresent()) {
                                int index = sharedStringIndex.orElseThrow();
                                cells.add(CellValueReference.shared(index));
                                sharedStringIndexes.add(index);
                            } else {
                                cells.add(CellValueReference.direct(""));
                            }
                        } else if (!cellText.isEmpty()) {
                            cells.add(CellValueReference.direct(cellText.toString()));
                        } else {
                            cells.add(CellValueReference.direct(cellValue.toString()));
                        }
                        inCell = false;
                        inText = false;
                        inValue = false;
                    }
                }
            }
            reader.close();
        } catch (IOException | XMLStreamException ex) {
            return List.of();
        }
        Map<Integer, String> sharedStrings = resolveSharedStrings(zip, Set.copyOf(sharedStringIndexes));
        List<String> values = new ArrayList<>();
        for (CellValueReference cell : cells) {
            values.add(cell.sharedStringIndex()
                    .map(index -> sharedStrings.getOrDefault(index, ""))
                    .orElseGet(cell::value));
        }
        return List.copyOf(values);
    }

    private Map<Integer, String> resolveSharedStrings(ZipFile zip, Set<Integer> indexes) {
        if (indexes.isEmpty()) {
            return Map.of();
        }
        ZipEntry sharedStringsEntry = zip.getEntry("xl/sharedStrings.xml");
        if (sharedStringsEntry == null) {
            return Map.of();
        }
        return scanSharedStrings(zip, sharedStringsEntry, indexes).valuesByIndex();
    }

    private static boolean isWorksheet(String lowercaseName) {
        return lowercaseName.startsWith("xl/worksheets/") && lowercaseName.endsWith(".xml");
    }

    private static int columnIndex(String cellReference) {
        if (cellReference == null || cellReference.isBlank()) {
            return 0;
        }
        int column = 0;
        String upperCaseReference = cellReference.toUpperCase(Locale.ROOT);
        for (int index = 0; index < upperCaseReference.length(); index++) {
            char character = upperCaseReference.charAt(index);
            if (character >= 'A' && character <= 'Z') {
                column = (column * 26) + character - 'A' + 1;
            } else if (Character.isDigit(character)) {
                break;
            } else {
                return 0;
            }
        }
        return column;
    }

    private static String attribute(XMLStreamReader reader, String name) {
        return reader.getAttributeValue(null, name);
    }

    private boolean appendLimited(StringBuilder builder, String text) {
        int remaining = maxTextCharacters + 1 - builder.length();
        if (remaining > 0) {
            builder.append(text, 0, Math.min(remaining, text.length()));
        }
        return text.length() > remaining || builder.length() > maxTextCharacters;
    }

    private static Optional<Integer> positiveInt(String value) {
        if (value == null || value.isBlank()) {
            return Optional.empty();
        }
        try {
            int parsed = Integer.parseInt(value.trim());
            return parsed >= 0 ? Optional.of(parsed) : Optional.empty();
        } catch (NumberFormatException ex) {
            return Optional.empty();
        }
    }

    private static List<String> trimTrailingEmpty(List<String> values) {
        int last = values.size();
        while (last > 0 && values.get(last - 1).isEmpty()) {
            last--;
        }
        return List.copyOf(values.subList(0, last));
    }

    private static Map<String, String> keyValuePairs(List<String> values) {
        Map<String, String> pairs = new LinkedHashMap<>();
        for (int index = 0; index + 1 < values.size(); index += 2) {
            pairs.put(values.get(index), values.get(index + 1));
        }
        return Map.copyOf(pairs);
    }

    private static String unescapeXml(String value) {
        return value.replace("&quot;", "\"").replace("&gt;", ">").replace("&lt;", "<")
                .replace("&amp;", "&");
    }

    private static final class ZipStats {
        private int entries;
        private long uncompressedBytes;
    }

    private record WorkbookSheet(String name, String relationshipId, String state) {

        boolean hidden() {
            return "hidden".equalsIgnoreCase(state) || veryHidden();
        }

        boolean veryHidden() {
            return "veryHidden".equalsIgnoreCase(state);
        }
    }

    private record WorksheetScanResult(
            boolean formulaFound,
            boolean columnLimitExceeded,
            boolean textLimitExceeded,
            boolean malformed,
            Map<Integer, String> headerValues,
            Map<Integer, Integer> headerSharedStringIndexes
    ) {
    }

    private record SharedStringScanResult(
            boolean textLimitExceeded,
            boolean malformed,
            Map<Integer, String> valuesByIndex
    ) {
    }

    private record HeaderValues(List<String> values, boolean textLimitExceeded) {
    }

    private record CellValueReference(String value, Optional<Integer> sharedStringIndex) {

        static CellValueReference direct(String value) {
            return new CellValueReference(value, Optional.empty());
        }

        static CellValueReference shared(int index) {
            return new CellValueReference("", Optional.of(index));
        }
    }
}
