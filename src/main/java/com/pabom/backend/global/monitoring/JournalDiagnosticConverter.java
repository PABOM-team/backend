package com.pabom.backend.global.monitoring;

import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.pattern.CompositeConverter;

/**
 * Keeps console diagnostics readable while distinguishing continuation lines from standalone monitoring events.
 */
public final class JournalDiagnosticConverter extends CompositeConverter<ILoggingEvent> {

    // At most 16 KB as UTF-8, below journald's default 48 KB line limit.
    private static final int MAX_SEGMENT_CHARS = 4096;
    private static final String LOCAL_PREFIX = "| ";

    @Override
    protected String transform(ILoggingEvent event, String formatted) {
        StringBuilder output = new StringBuilder(formatted.length());
        formatted.replace('\0', '\n').lines().forEachOrdered(line -> appendDiagnosticLine(output, line));
        return output.toString();
    }

    private void appendDiagnosticLine(StringBuilder output, String line) {
        int start = 0;
        do {
            int end = Math.min(start + MAX_SEGMENT_CHARS, line.length());
            if (end < line.length() && Character.isHighSurrogate(line.charAt(end - 1))) {
                end--;
            }
            if (!output.isEmpty() || line.stripLeading().startsWith("{") || line.stripLeading().startsWith("<")) {
                output.append(LOCAL_PREFIX);
            }
            output.append(line, start, end).append('\n');
            start = end;
        } while (start < line.length());
    }
}
