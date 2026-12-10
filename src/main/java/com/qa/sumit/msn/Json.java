package com.qa.sumit.msn;

import com.google.gson.FieldNamingPolicy;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Map;

/** JSON read/write. Field names are written in snake_case, like the Python run files. */
public final class Json {
    private Json() {}

    public static final Gson GSON = new GsonBuilder()
            .setPrettyPrinting()
            .disableHtmlEscaping()
            .setFieldNamingPolicy(FieldNamingPolicy.LOWER_CASE_WITH_UNDERSCORES)
            .create();

    public static final Type MAP = new TypeToken<Map<String, Object>>() {}.getType();

    public static List<Geo> readGeos(Path file) {
        try {
            String text = Files.readString(file, StandardCharsets.UTF_8);
            List<Geo> geos = GSON.fromJson(text, new TypeToken<List<Geo>>() {}.getType());
            if (geos == null) {
                throw new Util.Abort("Config file is empty: " + file.toAbsolutePath());
            }
            return geos;
        } catch (IOException e) {
            throw new Util.Abort("Can't read config file " + file.toAbsolutePath() + ": " + e.getMessage());
        } catch (com.google.gson.JsonParseException e) {
            throw new Util.Abort("Config file " + file.toAbsolutePath() + " is not valid JSON: " + e.getMessage());
        }
    }

    public static <T> T read(Path file, Class<T> type) throws IOException {
        return GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), type);
    }

    /** Writes to a .tmp file first, then replaces the target (a crash never leaves half a file). */
    public static void writeAtomic(Path file, Object data) {
        try {
            Path parent = file.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(tmp, GSON.toJson(data), StandardCharsets.UTF_8);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
