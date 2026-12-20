package com.aemtoolkit.core.util;

import java.io.IOException;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Minimal RFC 4180 CSV writer.
 * Cells that a spreadsheet could interpret as a formula (=, +, -, @) are prefixed with an apostrophe,
 * because asset metadata is user-controlled and these CSVs are opened in Excel.
 */
public final class CsvWriter {

    private static final Pattern PLAIN_NUMBER = Pattern.compile("-?\\d+(\\.\\d+)?");

    private CsvWriter() {
    }

    public static String cell(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        String v = value;
        char first = v.charAt(0);
        if ((first == '=' || first == '+' || first == '-' || first == '@' || first == '\t' || first == '\r')
                && !PLAIN_NUMBER.matcher(v).matches()) {
            v = "'" + v;
        }
        boolean needsQuotes = v.indexOf(',') >= 0 || v.indexOf('"') >= 0 || v.indexOf('\n') >= 0
                || v.indexOf('\r') >= 0 || v.startsWith(" ") || v.endsWith(" ");
        if (needsQuotes) {
            return '"' + v.replace("\"", "\"\"") + '"';
        }
        return v;
    }

    public static void writeRow(Appendable out, List<String> cells) throws IOException {
        for (int i = 0; i < cells.size(); i++) {
            if (i > 0) {
                out.append(',');
            }
            out.append(cell(cells.get(i)));
        }
        out.append("\r\n");
    }
}
