package com.qa.sumit.msn;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.apache.poi.xssf.usermodel.XSSFColor;
import org.apache.poi.xssf.usermodel.XSSFFont;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Pattern;

import static com.qa.sumit.msn.Settings.BLUE_CODES;
import static com.qa.sumit.msn.Settings.RED_CODES;
import static com.qa.sumit.msn.Util.say;

/** Reading the report CSVs and writing the Excel sheets (Python: csv + openpyxl). */
public final class Sheets {
    private Sheets() {}

    private static final Pattern NUMBER = Pattern.compile("-?\\d+(\\.\\d+)?");
    private static final Pattern SIZE = Pattern.compile("(?i)\\d+x\\d+");
    private static final int MAX_CELL = 32_767;              // Excel's cell text limit

    // ======================= CSV =======================
    /** Reads a CSV (handles quotes and a UTF-8 BOM). */
    public static List<List<String>> readCsv(Path path) throws IOException {
        String text = Files.readString(path, StandardCharsets.UTF_8);
        if (text.startsWith("﻿")) {
            text = text.substring(1);
        }
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false;
        boolean any = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            any = true;
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                        cell.append('"');
                        i++;
                    } else {
                        quoted = false;
                    }
                } else {
                    cell.append(c);
                }
            } else if (c == '"') {
                quoted = true;
            } else if (c == ',') {
                row.add(cell.toString());
                cell.setLength(0);
            } else if (c == '\n' || c == '\r') {
                if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') {
                    i++;
                }
                row.add(cell.toString());
                cell.setLength(0);
                rows.add(row);
                row = new ArrayList<>();
                any = false;
            } else {
                cell.append(c);
            }
        }
        if (any) {
            row.add(cell.toString());
            rows.add(row);
        }
        // Python's csv.reader gives [] for an empty line
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).size() == 1 && rows.get(i).get(0).isEmpty()) {
                rows.set(i, new ArrayList<>());
            }
        }
        return rows;
    }

    private static boolean blank(List<String> r) {
        return r.stream().allMatch(c -> c.strip().isEmpty());
    }

    private static List<String> nonEmpty(List<String> r) {
        return r.stream().map(String::strip).filter(c -> !c.isEmpty()).toList();
    }

    /**
     * Leaves out the trap script's rates block (a lone ad-size row like '300x250' followed by
     * 'creative,cpm' / '-------,-------,creative,cpm' rows) - for the Excel sheets only;
     * the saved CSV report keeps everything.
     */
    public static List<List<String>> stripRates(List<List<String>> rows) {
        List<List<String>> out = new ArrayList<>();
        boolean inBlock = false;
        for (List<String> r : rows) {
            List<String> ne = nonEmpty(r);
            if (ne.size() == 1 && SIZE.matcher(ne.get(0)).matches()) {
                inBlock = true;
                while (!out.isEmpty() && blank(last(out))) {
                    out.remove(out.size() - 1);                   // blank rows before the block
                }
                if (!out.isEmpty() && !last(out).isEmpty() && last(out).get(0).strip().startsWith("url :")) {
                    out.remove(out.size() - 1);                   // its own url line, if it has one
                    while (!out.isEmpty() && blank(last(out))) {
                        out.remove(out.size() - 1);
                    }
                }
                if (!out.isEmpty()) {
                    out.add(new ArrayList<>());                   // one blank row after the sessions
                }
                continue;
            }
            if (inBlock) {
                if (!ne.isEmpty() && (ne.get(0).startsWith("url :") || ne.get(0).equals("Session"))) {
                    inBlock = false;                              // next session starts
                } else {
                    continue;                                     // rate row or blank row inside the block
                }
            }
            out.add(r);
        }
        while (!out.isEmpty() && blank(last(out))) {
            out.remove(out.size() - 1);
        }
        return out;
    }

    private static List<String> last(List<List<String>> l) {
        return l.get(l.size() - 1);
    }

    /** reports/<name>.xlsx, or "<name> (2).xlsx", ... - an old sheet is never overwritten. */
    public static Path uniquePath(Path dir, String name, String ext) {
        Path out = dir.resolve(name + ext);
        int n = 2;
        while (Files.exists(out)) {
            out = dir.resolve(name + " (" + n + ")" + ext);
            n++;
        }
        return out;
    }

    // ======================= workbook =======================
    /** A workbook that keeps its own row counter per sheet (like openpyxl's ws.append). */
    public static final class Book {
        final XSSFWorkbook wb = new XSSFWorkbook();
        private final Map<Sheet, Integer> nextRow = new HashMap<>();
        private final Map<String, XSSFCellStyle> styles = new HashMap<>();
        private final Set<String> titles = new HashSet<>();

        public Sheet sheet(String wanted) {
            String title = wanted.replaceAll("[\\\\/*?:\\[\\]]", "-");
            title = title.length() > 31 ? title.substring(0, 31) : title;
            if (title.isBlank()) {
                title = "Geo";
            }
            String base = title;
            int n = 2;
            while (titles.contains(title.toLowerCase())) {
                title = base.substring(0, Math.min(28, base.length())) + "-" + n++;
            }
            titles.add(title.toLowerCase());
            Sheet s = wb.createSheet(title);
            nextRow.put(s, 0);
            return s;
        }

        public int rowCount(Sheet s) {
            return nextRow.get(s);
        }

        /** Adds a row; numbers become numeric cells. colorCodes = red/blue font for network codes. */
        public Row append(Sheet s, List<String> values, boolean colorCodes) {
            int idx = nextRow.get(s);
            nextRow.put(s, idx + 1);
            Row row = s.createRow(idx);
            for (int i = 0; i < values.size(); i++) {
                String v = values.get(i);
                if (v == null || v.isEmpty()) {
                    continue;
                }
                Cell c = row.createCell(i);
                if (NUMBER.matcher(v.strip()).matches()) {
                    c.setCellValue(Double.parseDouble(v.strip()));
                } else {
                    c.setCellValue(v.length() > MAX_CELL ? v.substring(0, MAX_CELL) : v);
                }
                if (colorCodes) {
                    if (RED_CODES.stream().anyMatch(v::contains)) {
                        c.setCellStyle(style("red", false, false, "FF0000", null, null));
                    } else if (BLUE_CODES.stream().anyMatch(v::contains)) {
                        c.setCellStyle(style("blue", false, false, "0000FF", null, null));
                    }
                }
            }
            return row;
        }

        public void blank(Sheet s, int n) {
            nextRow.merge(s, n, Integer::sum);
        }

        public XSSFCellStyle style(String key, boolean bold, boolean italic, String fontHex, Short size, String fillHex) {
            return styles.computeIfAbsent(key, k -> {
                XSSFCellStyle st = wb.createCellStyle();
                XSSFFont f = wb.createFont();
                f.setBold(bold);
                f.setItalic(italic);
                if (fontHex != null) {
                    f.setColor(color(fontHex));
                }
                if (size != null) {
                    f.setFontHeightInPoints(size);
                }
                st.setFont(f);
                if (fillHex != null) {
                    st.setFillForegroundColor(color(fillHex));
                    st.setFillPattern(FillPatternType.SOLID_FOREGROUND);
                }
                return st;
            });
        }

        private static XSSFColor color(String hex) {
            int rgb = Integer.parseInt(hex, 16);
            return new XSSFColor(new byte[] {(byte) (rgb >> 16), (byte) (rgb >> 8), (byte) rgb}, null);
        }

        public static void widths(Sheet s, int first, int others) {
            s.setColumnWidth(0, first * 256);
            for (int col = 1; col <= 15; col++) {                 // B..P
                s.setColumnWidth(col, others * 256);
            }
        }

        public boolean isEmpty() {
            return wb.getNumberOfSheets() == 0;
        }

        public void save(Path out) throws IOException {
            Files.createDirectories(out.toAbsolutePath().getParent());
            try (OutputStream os = Files.newOutputStream(out)) {
                wb.write(os);
            }
            wb.close();
        }
    }

    // ======================= geos / sections sheet =======================
    /**
     * One tab per entry (tab name -> report CSVs, written one after the other with 4 blank rows
     * between). stripRates = leave out the rates block. extra = add more tabs (sections: Rates).
     * Returns the saved file, or null if there was nothing to write.
     */
    public static Path writeTabs(Path dir, String name, LinkedHashMap<String, List<Path>> tabs,
                                 boolean stripRates, Consumer<Book> extra) throws IOException {
        Book book = new Book();
        for (Map.Entry<String, List<Path>> tab : tabs.entrySet()) {
            List<Path> files = tab.getValue();
            if (files.isEmpty()) {
                continue;
            }
            Sheet ws = book.sheet(tab.getKey());
            for (int i = 0; i < files.size(); i++) {
                List<List<String>> rows;
                try {
                    rows = readCsv(files.get(i));
                    if (stripRates) {
                        rows = stripRates(rows);
                    }
                } catch (IOException e) {
                    say("  ! could not read " + files.get(i) + ": " + e.getMessage());
                    continue;
                }
                for (List<String> r : rows) {
                    book.append(ws, r, true);
                }
                if (i < files.size() - 1) {
                    book.blank(ws, 4);
                }
            }
            Book.widths(ws, 18, 20);
        }
        if (book.isEmpty()) {
            book.wb.close();
            return null;
        }
        if (extra != null) {
            extra.accept(book);
        }
        Path out = uniquePath(dir, name, ".xlsx");
        book.save(out);
        return out;
    }
}
