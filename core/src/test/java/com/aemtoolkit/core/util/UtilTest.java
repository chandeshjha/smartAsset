package com.aemtoolkit.core.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

class UtilTest {

    @Test
    void redactsSecretsAndPii() {
        String out = Redactor.redact("user bob@example.com from 10.1.2.3 password=hunter2 Authorization: Bearer abc.def-ghi");
        assertFalse(out.contains("bob@example.com"));
        assertFalse(out.contains("10.1.2.3"));
        assertFalse(out.contains("hunter2"));
        assertFalse(out.contains("abc.def-ghi"));
    }

    @Test
    void csvQuotesAndNeutralisesFormulas() throws Exception {
        assertEquals("plain", CsvWriter.cell("plain"));
        assertEquals("\"a,b\"", CsvWriter.cell("a,b"));
        assertEquals("\"say \"\"hi\"\"\"", CsvWriter.cell("say \"hi\""));
        assertEquals("'=HYPERLINK(\"x\")".replace("\"", "\"\""), CsvWriter.cell("=HYPERLINK(\"x\")").replaceAll("^\"|\"$", ""));
        assertEquals("'@cmd", CsvWriter.cell("@cmd"));
        assertEquals("-5", CsvWriter.cell("-5"));          // real numbers are left alone
        assertEquals("'-cmd", CsvWriter.cell("-cmd"));
        StringBuilder sb = new StringBuilder();
        CsvWriter.writeRow(sb, Arrays.asList("a", "b c", null));
        assertEquals("a,b c,\r\n", sb.toString());
    }
}
