package com.orbis.common;

import java.nio.charset.StandardCharsets;
import java.util.List;

/** RFC 4180 CSV with protection against spreadsheet formula injection in text cells. */
public final class Csv {
    private Csv() {}

    public static byte[] render(List<String> headers, List<List<Object>> rows) {
        StringBuilder sb = new StringBuilder("\uFEFF");
        sb.append(String.join(",", headers.stream().map(h -> cell(h, true)).toList())).append("\r\n");
        for (List<Object> row : rows) {
            sb.append(String.join(",", row.stream().map(v -> cell(v, false)).toList())).append("\r\n");
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    public static String cell(Object v, boolean header) {
        if (v == null) return "";
        boolean numeric = v instanceof Number;
        String s = v instanceof java.math.BigDecimal d ? d.stripTrailingZeros().setScale(Math.max(d.stripTrailingZeros().scale(), 2)).toPlainString() : v.toString();
        // Text starting with = + - @ (or tab/CR) would be executed as a formula by spreadsheet programs.
        if (!numeric && !s.isEmpty() && "=+-@\t\r".indexOf(s.charAt(0)) >= 0) s = "'" + s;
        if (s.contains(",") || s.contains("\"") || s.contains("\n") || s.contains("\r")) s = "\"" + s.replace("\"", "\"\"") + "\"";
        return s;
    }
}
