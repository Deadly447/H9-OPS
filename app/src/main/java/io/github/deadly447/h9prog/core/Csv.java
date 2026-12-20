package io.github.deadly447.h9prog.core;

import java.util.ArrayList;
import java.util.List;

/** A CSV reader that splits rows as Python's csv.reader does (the one CHIRP uses). */
public final class Csv {
    private Csv() {}

    /** One row and the file line it starts on (1 = first line). */
    public static final class Record {
        public final int line;
        public final List<String> fields;
        Record(int line, List<String> fields) { this.line = line; this.fields = fields; }
        /** A line with nothing on it (csv.reader gives []). */
        public boolean blank() { return fields.isEmpty(); }
    }

    public static List<Record> read(String text) {
        if (text.startsWith("\uFEFF")) text = text.substring(1);      // utf-8-sig
        List<Record> out = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder f = new StringBuilder();
        int line = 1, start = 1, n = text.length(), i = 0;
        boolean quoted = false, any = false;
        while (i < n) {
            char c = text.charAt(i);
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < n && text.charAt(i + 1) == '"') { f.append('"'); i += 2; continue; }
                    quoted = false;
                } else {
                    if (c == '\n') line++;
                    f.append(c);
                }
                i++;
                continue;
            }
            if (c == '"' && f.length() == 0) { quoted = true; any = true; i++; continue; }
            if (c == ',') { row.add(f.toString()); f.setLength(0); any = true; i++; continue; }
            if (c == '\r' || c == '\n') {
                if (any || f.length() > 0) row.add(f.toString());
                out.add(new Record(start, row));
                row = new ArrayList<>();
                f.setLength(0);
                any = false;
                if (c == '\r' && i + 1 < n && text.charAt(i + 1) == '\n') i++;
                i++;
                line++;
                start = line;
                continue;
            }
            f.append(c);
            any = true;
            i++;
        }
        if (any || f.length() > 0 || !row.isEmpty()) {
            row.add(f.toString());
            out.add(new Record(start, row));
        }
        return out;
    }
}
