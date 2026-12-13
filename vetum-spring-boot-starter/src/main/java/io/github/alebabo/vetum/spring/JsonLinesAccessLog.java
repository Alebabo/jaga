package io.github.alebabo.vetum.spring;

import io.github.alebabo.vetum.core.AccessLog;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

/**
 * Writes agent reads as JSON lines to a file and to the {@code vetum.access} logger, and keeps the
 * last {@code recent} entries in memory for the activity view.
 */
public class JsonLinesAccessLog implements AccessLog, AutoCloseable {

    private final JsonLinesFile file;
    private final int capacity;
    private final Deque<Entry> recent = new ArrayDeque<>();

    public JsonLinesAccessLog(Path file, int recent) {
        this.file = new JsonLinesFile(file, "vetum.access");
        this.capacity = recent;
    }

    @Override
    public void record(Entry entry) {
        file.append(entry);
        synchronized (recent) {
            if (capacity <= 0) {
                return;
            }
            if (recent.size() == capacity) {
                recent.removeFirst();
            }
            recent.addLast(entry);
        }
    }

    @Override
    public List<Entry> recent(String agent) {
        synchronized (recent) {
            return recent.stream().filter(e -> agent.equals(e.agent())).toList();
        }
    }

    @Override
    public void close() throws IOException {
        file.close();
    }

    public Path file() {
        return file.file();
    }
}
