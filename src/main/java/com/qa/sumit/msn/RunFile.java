package com.qa.sumit.msn;

import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Status file of a geos / sections run: logs/geos_run_<...>.json, logs/sections_run_<...>.json.
 * Same layout as the Python files: {"started", "planned": ["Geo|Homepage", ...], "results": {...}}.
 */
public final class RunFile {
    public String started;
    public List<String> planned = new ArrayList<>();
    public Map<String, Result> results = new LinkedHashMap<>();

    /** Result of one window (one geo page / one section window). */
    public static final class Result {
        public String status = "";
        public String reason = "";
        public List<String> csv = new ArrayList<>();
        public String url = "";
        public String vpn;
        public Integer v3;
        public List<List<Object>> summary = new ArrayList<>();
        public String time;

        public static Result of(String status, String reason) {
            Result r = new Result();
            r.status = status;
            r.reason = reason;
            return r;
        }

        public boolean ok() {
            return "OK".equals(status);
        }
    }

    public LocalDateTime startedAt() {
        return LocalDateTime.parse(started);
    }

    public static void save(Path path, LocalDateTime started, List<String> planned, Map<String, Result> results) {
        RunFile f = new RunFile();
        f.started = started.format(Util.ISO);
        f.planned = new ArrayList<>(planned);
        synchronized (results) {
            f.results = new LinkedHashMap<>(results);
        }
        Json.writeAtomic(path, f);
    }

    public static RunFile load(Path path) throws IOException {
        RunFile f = Json.read(path, RunFile.class);
        if (f == null || f.started == null) {
            throw new IOException("not a run file: " + path);
        }
        if (f.planned == null) {
            f.planned = new ArrayList<>();
        }
        if (f.results == null) {
            f.results = new LinkedHashMap<>();
        }
        return f;
    }
}
