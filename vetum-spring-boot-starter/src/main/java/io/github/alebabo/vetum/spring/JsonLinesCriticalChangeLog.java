package io.github.alebabo.vetum.spring;

import io.github.alebabo.vetum.core.CriticalChangeLog;
import java.io.IOException;
import java.nio.file.Path;

/**
 * Writes critical changes as JSON lines to a file and to the {@code vetum.critical} logger.
 */
public class JsonLinesCriticalChangeLog implements CriticalChangeLog, AutoCloseable {

    private final JsonLinesFile file;

    public JsonLinesCriticalChangeLog(Path file) {
        this.file = new JsonLinesFile(file, "vetum.critical");
    }

    @Override
    public void record(Entry entry) {
        file.append(entry);
    }

    @Override
    public void close() throws IOException {
        file.close();
    }

    public Path file() {
        return file.file();
    }
}
