package com.healix.obs.perf.driver;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Objects;

/** 将运行结果以 JSON 落盘，便于重复比较。 */
public final class PerfRunResultStore {

    private final ObjectMapper mapper =
            new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);

    public Path save(PerfRunResult result) throws IOException {
        Objects.requireNonNull(result, "result");
        Path dir = result.config().outputDir();
        Files.createDirectories(dir);
        Path file = dir.resolve(result.runId() + ".json");
        mapper.writeValue(file.toFile(), result.toMap());
        return file;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> load(Path file) throws IOException {
        return mapper.readValue(file.toFile(), Map.class);
    }

    public static double trackADouble(Map<String, Object> root, String key) {
        Object trackA = root.get("trackA");
        if (!(trackA instanceof Map<?, ?> m)) {
            throw new IllegalArgumentException("missing trackA");
        }
        Object v = m.get(key);
        if (v instanceof Number n) {
            return n.doubleValue();
        }
        throw new IllegalArgumentException("missing trackA." + key);
    }

    public static boolean trackBSimulated(Map<String, Object> root) {
        Object trackB = root.get("trackB");
        if (!(trackB instanceof Map<?, ?> m)) {
            return false;
        }
        Object sim = m.get("simulated");
        return Boolean.TRUE.equals(sim) || "true".equalsIgnoreCase(String.valueOf(sim));
    }
}
