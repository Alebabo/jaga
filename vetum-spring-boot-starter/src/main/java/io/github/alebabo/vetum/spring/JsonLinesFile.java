package io.github.alebabo.vetum.spring;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

/**
 * Appends one JSON object per line to a file and mirrors each line to a logger, so it can also be
 * shipped by the application's normal logging. Each line is flushed before {@link #append} returns.
 */
class JsonLinesFile implements AutoCloseable {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final Path file;
    private final Logger log;
    private BufferedWriter writer;

    JsonLinesFile(Path file, String loggerName) {
        this.file = file;
        this.log = LoggerFactory.getLogger(loggerName);
    }

    synchronized void append(Object entry) {
        String line = JSON.writeValueAsString(entry);
        log.info(line);
        try {
            if (writer == null || !Files.exists(file)) {
                close();
                if (file.getParent() != null) {
                    Files.createDirectories(file.getParent());
                }
                writer = Files.newBufferedWriter(file, StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            }
            writer.write(line);
            writer.newLine();
            writer.flush();
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot write " + file, e);
        }
    }

    @Override
    public synchronized void close() throws IOException {
        if (writer != null) {
            writer.close();
            writer = null;
        }
    }

    Path file() {
        return file;
    }
}
