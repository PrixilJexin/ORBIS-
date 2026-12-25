package com.orbis.common;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.exc.InvalidFormatException;
import com.fasterxml.jackson.databind.exc.UnrecognizedPropertyException;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import java.io.IOException;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.ByteBuffer;
import java.util.*;
import java.util.function.Function;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

/**
 * Bulk import of master data from CSV. Every row is bound to the same request record the single-record endpoint uses and
 * checked with the same validation; the file is written only if every row is valid, and then in one transaction, so an
 * import is never half-applied. Headers are the request's field names (case, spaces and underscores ignored).
 */
@Component
public class CsvImporter {
    public static final long MAX_BYTES = 2L * 1024 * 1024;
    public static final int MAX_ROWS = 5000;

    public record RowError(int row, String field, String message) {}
    public record Report(boolean dryRun, int rows, int imported, List<RowError> errors) {}

    private final ObjectMapper mapper;
    private final Validator validator;
    private final TransactionTemplate tx;

    public CsvImporter(ObjectMapper mapper, Validator validator, TransactionTemplate tx) {
        this.mapper = mapper;
        this.validator = validator;
        this.tx = tx;
    }

    /** Header line for a request type, for the downloadable template. */
    public static String template(Class<? extends Record> type) {
        return String.join(",", Arrays.stream(type.getRecordComponents()).map(java.lang.reflect.RecordComponent::getName).toList()) + "\r\n";
    }

    /**
     * @param uniqueKey optional: extracts a business key that must not repeat inside the file (null keys are ignored)
     * @param create    persists one row; a BusinessException from it is reported against the row and rolls back the whole file
     */
    public <T extends Record> Report run(MultipartFile file, Class<T> type, boolean dryRun, Function<T, String> uniqueKey, java.util.function.Consumer<T> create) {
        List<List<String>> table = parse(file);
        if (table.isEmpty()) throw BusinessException.rule("EMPTY_FILE", "The file has no header row");
        Map<String, String> fields = new HashMap<>();
        for (var c : type.getRecordComponents()) fields.put(norm(c.getName()), c.getName());
        List<String> header = table.get(0);
        List<String> columns = new ArrayList<>();
        List<RowError> errors = new ArrayList<>();
        for (String h : header) {
            String f = fields.get(norm(h));
            if (f == null && !h.isBlank()) errors.add(new RowError(1, h, "Unknown column. Allowed: " + String.join(", ", fields.values().stream().sorted().toList())));
            if (f != null && columns.contains(f)) errors.add(new RowError(1, h, "Column appears twice"));
            columns.add(f);
        }
        if (!errors.isEmpty()) return new Report(dryRun, 0, 0, errors);
        List<List<String>> data = table.subList(1, table.size()).stream().filter(r -> r.stream().anyMatch(v -> !v.isBlank())).toList();
        if (data.size() > MAX_ROWS) throw BusinessException.rule("TOO_MANY_ROWS", "At most " + MAX_ROWS + " rows per file; split the file");

        List<T> records = new ArrayList<>();
        Map<String, Integer> seen = new HashMap<>();
        for (int i = 0; i < data.size(); i++) {
            int rowNo = i + 2;   // 1-based, header is row 1: matches what a spreadsheet shows
            List<String> cells = data.get(i);
            if (cells.size() > header.size()) { errors.add(new RowError(rowNo, null, "Row has more cells than the header")); continue; }
            Map<String, Object> m = new LinkedHashMap<>();
            for (int c = 0; c < cells.size(); c++) {
                String v = cells.get(c).strip();
                if (columns.get(c) != null && !v.isEmpty()) m.put(columns.get(c), v);
            }
            T rec;
            try {
                rec = mapper.convertValue(m, type);
            } catch (IllegalArgumentException e) {
                errors.add(new RowError(rowNo, fieldOf(e), "Invalid value")); continue;
            }
            for (ConstraintViolation<T> v : validator.validate(rec)) errors.add(new RowError(rowNo, v.getPropertyPath().toString(), v.getMessage()));
            String key = uniqueKey == null ? null : uniqueKey.apply(rec);
            if (key != null) {
                Integer first = seen.putIfAbsent(key.toLowerCase(Locale.ROOT), rowNo);
                if (first != null) errors.add(new RowError(rowNo, null, "Duplicate of row " + first + " (" + key + ")"));
            }
            records.add(rec);
        }
        errors.sort(Comparator.comparingInt(RowError::row));
        if (!errors.isEmpty() || dryRun) return new Report(dryRun, data.size(), 0, errors);

        int[] row = {0};
        try {
            tx.executeWithoutResult(s -> { for (T r : records) { create.accept(r); row[0]++; } });
        } catch (BusinessException e) {
            return new Report(false, data.size(), 0, List.of(new RowError(row[0] + 2, null, e.getMessage() + " (nothing was imported)")));
        } catch (org.springframework.dao.DataIntegrityViolationException e) {
            return new Report(false, data.size(), 0, List.of(new RowError(0, null, "The file conflicts with existing records (for example a code that already exists); nothing was imported")));
        }
        return new Report(false, data.size(), records.size(), List.of());
    }

    private static String fieldOf(IllegalArgumentException e) {
        if (e.getCause() instanceof InvalidFormatException f && !f.getPath().isEmpty()) return f.getPath().get(0).getFieldName();
        if (e.getCause() instanceof UnrecognizedPropertyException u) return u.getPropertyName();
        return null;
    }

    private static String norm(String s) { return s.replaceAll("[\\s_\\-]", "").toLowerCase(Locale.ROOT); }

    /** RFC 4180 with the usual spreadsheet extras: UTF-8 BOM, CRLF or LF, quoted fields with "" and line breaks, ',' or ';' separator. */
    static List<List<String>> parse(MultipartFile file) {
        if (file == null || file.isEmpty()) throw BusinessException.rule("EMPTY_FILE", "Choose a CSV file");
        if (file.getSize() > MAX_BYTES) throw new BusinessException(HttpStatus.PAYLOAD_TOO_LARGE, "FILE_TOO_LARGE", "CSV files may be at most 2 MB");
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(file.getBytes())).toString();
        } catch (CharacterCodingException e) {
            throw BusinessException.rule("NOT_UTF8", "Save the file as CSV UTF-8 (in Excel: File > Save As > CSV UTF-8)");
        } catch (IOException e) {
            throw BusinessException.rule("UNREADABLE_FILE", "The file could not be read");
        }
        if (text.startsWith("\uFEFF")) text = text.substring(1);
        int nl = text.indexOf('\n');
        String first = nl < 0 ? text : text.substring(0, nl);
        char sep = first.chars().filter(ch -> ch == ';').count() > first.chars().filter(ch -> ch == ',').count() ? ';' : ',';

        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false, any = false;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (quoted) {
                if (ch == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') { cell.append('"'); i++; } else quoted = false;
                } else cell.append(ch);
            } else if (ch == '"' && cell.isEmpty()) { quoted = true; any = true; }
            else if (ch == sep) { row.add(cell.toString()); cell.setLength(0); any = true; }
            else if (ch == '\n' || ch == '\r') {
                if (ch == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') i++;
                row.add(cell.toString()); cell.setLength(0);
                rows.add(row); row = new ArrayList<>(); any = false;
            } else { cell.append(ch); any = true; }
        }
        if (quoted) throw BusinessException.rule("MALFORMED_CSV", "A quoted value is not closed");
        if (any || !cell.isEmpty()) { row.add(cell.toString()); rows.add(row); }
        return rows;
    }
}
