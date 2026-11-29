package com.pabom.backend.event.export.presentation;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.io.Writer;

public final class CsvWriter {

    private final Writer writer;

    public CsvWriter(Writer writer) {
        this.writer = writer;
    }

    public void header(String header) {
        write("\ufeff" + header + "\r\n");
    }

    public void row(Object... cells) {
        var line = new StringBuilder();
        for (int i = 0; i < cells.length; i++) {
            if (i > 0) {
                line.append(',');
            }
            if (cells[i] != null) {
                appendCell(line, cells[i].toString());
            }
        }
        write(line.append("\r\n").toString());
    }

    private void appendCell(StringBuilder line, String value) {
        // 스프레드시트가 공백 뒤 수식 또는 제어 문자로 시작하는 셀을 실행하지 못하게 한다.
        String trimmed = value.stripLeading();
        if (!value.isEmpty() && ("\t\r\n".indexOf(value.charAt(0)) >= 0
                || !trimmed.isEmpty() && "=+-@＝＋－＠".indexOf(trimmed.charAt(0)) >= 0)) {
            value = "'" + value;
        }
        if (value.indexOf(',') >= 0 || value.indexOf('"') >= 0
                || value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0) {
            line.append('"').append(value.replace("\"", "\"\"")).append('"');
        } else {
            line.append(value);
        }
    }

    private void write(String value) {
        try {
            writer.write(value);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }
}
