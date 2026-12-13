package io.github.alebabo.jaga.spring;

import io.github.alebabo.jaga.core.CriticalChangeLog;
import java.io.IOException;
import java.nio.file.Path;

/**
 * Writes critical changes as JSON lines to a file and to the {@code jaga.critical} logger.
 */
public class JsonLinesCriticalChangeLog implements CriticalChangeLog, AutoCloseable {

    private final JsonLinesFile file;

    public JsonLinesCriticalChangeLog(Path file) {
        this.file = new JsonLinesFile(file, "jaga.critical");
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
