/*
 * Copyright © 2026 IKE Network (support@ike.network)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package network.ike.dashboard.app;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Optional;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.stream.Stream;

/**
 * The dashboard's own log (KEC, 2026-12-04: "we should have a dashboard log analogous to the komet log";
 * IKE-Network/ike-issues#1438): what the dashboard does and what goes wrong, from the window and from the
 * commands alike, in a file in the dashboard's log folder.
 *
 * <p>It is kept as Komet keeps its logs. Komet names a log by the time it started, writes each line as the
 * time, the level and the message, and removes a log after 30 days. The dashboard's file is named by the
 * day, {@code dashboard-<yyyyMMdd>.log}, because a command is a program of its own that runs for a moment:
 * a file for each start would be one for each command. Every program of the dashboard adds its lines to
 * the day's file, each with the time, the level, whether it is the window or a command, and its process.
 * A file is removed {@value #KEPT_DAYS} days after its day.
 *
 * <p>Nothing is written until a program of the dashboard starts the log, so a test that runs the
 * dashboard's code writes nothing in the person's log folder.
 *
 * <p>Plain Java, with what the JDK has and no JavaFX, so a command writes its lines with no window.
 */
final class DashboardLog {

    /** The start of the name of the dashboard's log. */
    static final String PREFIX = "dashboard-";

    /** The end of its name. */
    static final String SUFFIX = ".log";

    /** How many days a day's file is kept, as Komet keeps its logs. */
    static final int KEPT_DAYS = 30;

    /** The lines of the window. */
    static final String WINDOW = "window";

    /** The lines of a command. */
    static final String COMMAND = "command";

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyyMMdd");

    /** The time of a line, as Komet's log configuration writes it. */
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss,SSS");

    private static volatile Sink sink;

    private DashboardLog() {
    }

    /** Where the lines go, once the log is started. */
    private record Sink(Path folder, String source, Clock clock, Handler handler) {
    }

    /**
     * Starts the log for this program: its lines go to the day's file in the folder from now on, and the
     * files that are older than {@value #KEPT_DAYS} days are removed. What the libraries of the dashboard
     * report as a warning or worse is written too.
     *
     * @param folder the dashboard's log folder
     * @param source {@value #WINDOW} or {@value #COMMAND}
     */
    static void start(Path folder, String source) {
        start(folder, source, Clock.systemDefaultZone());
    }

    /**
     * Starts the log with a clock of the caller's.
     *
     * @param folder the dashboard's log folder
     * @param source {@value #WINDOW} or {@value #COMMAND}
     * @param clock  the time of each line and the day of each file
     */
    static synchronized void start(Path folder, String source, Clock clock) {
        stop();
        Handler handler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                if (record.getLevel().intValue() >= Level.WARNING.intValue()) {
                    String message = record.getLoggerName() + ": " + record.getMessage();
                    write(record.getLevel().intValue() >= Level.SEVERE.intValue() ? "ERROR" : "WARN", message, record.getThrown());
                }
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        sink = new Sink(folder, source, clock, handler);
        Logger.getLogger("").addHandler(handler);
        removeOld(folder, LocalDate.now(clock));
    }

    /** Stops the log: nothing more is written until it is started again. */
    static synchronized void stop() {
        Sink was = sink;
        sink = null;
        if (was != null) {
            Logger.getLogger("").removeHandler(was.handler());
        }
    }

    /**
     * The day's file, when the log is started.
     *
     * @return the file the next line goes to
     */
    static Optional<Path> file() {
        Sink to = sink;
        return to == null ? Optional.empty() : Optional.of(file(to.folder(), LocalDate.now(to.clock())));
    }

    /**
     * The file of a day.
     *
     * @param folder the dashboard's log folder
     * @param day    the day
     * @return such as {@code dashboard-20261204.log} in the folder
     */
    static Path file(Path folder, LocalDate day) {
        return folder.resolve(PREFIX + day.format(DAY) + SUFFIX);
    }

    /**
     * Writes what the dashboard did.
     *
     * @param message one or more sentences
     */
    static void info(String message) {
        write("INFO", message, null);
    }

    /**
     * Writes what the dashboard refused, or what did not go as asked.
     *
     * @param message one or more sentences
     */
    static void warn(String message) {
        write("WARN", message, null);
    }

    /**
     * Writes what went wrong, with where in the dashboard it did.
     *
     * @param message what the dashboard was doing
     * @param thrown  what was thrown, or {@code null}
     */
    static void error(String message, Throwable thrown) {
        write("ERROR", message, thrown);
    }

    /**
     * A stream that passes on what is printed to it and writes each whole line to the log as well: the
     * reply of a command that changes something is what the dashboard did.
     *
     * @param out where the reply goes
     * @return the stream to print the reply to
     */
    static java.io.PrintStream logging(java.io.PrintStream out) {
        return new java.io.PrintStream(new java.io.OutputStream() {
            private final java.io.ByteArrayOutputStream line = new java.io.ByteArrayOutputStream();

            @Override
            public void write(int one) {
                out.write(one);
                if (one == '\n') {
                    info(line.toString(StandardCharsets.UTF_8).strip());
                    line.reset();
                } else {
                    line.write(one);
                }
            }

            @Override
            public void flush() {
                out.flush();
            }
        }, true, StandardCharsets.UTF_8);
    }

    /** How many of this program's warnings and errors are kept for a problem report. */
    static final int RECENT_KEPT = 40;

    private static final DateTimeFormatter RECENT_TIME = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final Deque<String> RECENT = new ArrayDeque<>();

    /**
     * The warnings and errors this program wrote, the latest last: Help &gt; Report a Problem… offers to add
     * them to a report, and the person chooses. Each is a line, with the first line of what was thrown.
     *
     * @return the lines
     */
    static List<String> recent() {
        synchronized (RECENT) {
            return List.copyOf(RECENT);
        }
    }

    /** Keeps a warning or an error for {@link #recent()}, dropping the oldest past {@value #RECENT_KEPT}. */
    private static void keepRecent(LocalDateTime now, String level, String message, Throwable thrown) {
        String line = now.format(RECENT_TIME) + " " + level + " - " + Names.plain(message).strip()
                + (thrown == null ? "" : " (" + thrown.getClass().getName()
                + (thrown.getMessage() == null ? "" : ": " + thrown.getMessage().strip().lines().findFirst().orElse(""))
                + ")");
        synchronized (RECENT) {
            RECENT.addLast(line);
            while (RECENT.size() > RECENT_KEPT) {
                RECENT.removeFirst();
            }
        }
    }

    /** Forgets the warnings and errors kept, for a test. */
    static void forgetRecent() {
        synchronized (RECENT) {
            RECENT.clear();
        }
    }

    /** One line: the time, the level, the program and its process, and the message; then what was thrown. */
    private static void write(String level, String message, Throwable thrown) {
        Sink to = sink;
        if (to == null || message == null || message.isBlank()) {
            return;
        }
        LocalDateTime now = LocalDateTime.now(to.clock());
        if (!level.equals("INFO")) {
            keepRecent(now, level, message, thrown);
        }
        StringBuilder line = new StringBuilder();
        line.append(now.format(TIME)).append(" [").append(String.format("%-5s", level)).append("] ").append(to.source())
                .append(' ').append(ProcessHandle.current().pid()).append(" - ").append(Names.plain(message).strip()).append('\n');
        if (thrown != null) {
            StringWriter trace = new StringWriter();
            thrown.printStackTrace(new PrintWriter(trace, true));
            line.append(trace);
        }
        try {
            Files.createDirectories(to.folder());
            // One write for each line, added at the end: the window and the commands write to the same file.
            Files.write(file(to.folder(), now.toLocalDate()), line.toString().getBytes(StandardCharsets.UTF_8),
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            // A log that cannot be written must not stop what it would have recorded.
        }
    }

    /** Removes the day's files that are older than the days the log is kept. Nothing else in the folder is touched. */
    static void removeOld(Path folder, LocalDate today) {
        if (!Files.isDirectory(folder)) {
            return;
        }
        try (Stream<Path> files = Files.list(folder)) {
            for (Path file : files.toList()) {
                day(file).filter(day -> Duration.between(day.atStartOfDay(), today.atStartOfDay()).toDays() > KEPT_DAYS)
                        .ifPresent(old -> {
                            try {
                                Files.deleteIfExists(file);
                            } catch (IOException e) {
                                // It is tried again at the next start.
                            }
                        });
            }
        } catch (IOException e) {
            // A folder that cannot be listed has nothing the dashboard can remove.
        }
    }

    /** The day a file of the dashboard's log is of, by its name; empty for any other file. */
    private static Optional<LocalDate> day(Path file) {
        String name = file.getFileName().toString();
        if (!name.startsWith(PREFIX) || !name.endsWith(SUFFIX) || name.length() != PREFIX.length() + 8 + SUFFIX.length()) {
            return Optional.empty();
        }
        try {
            return Optional.of(LocalDate.parse(name.substring(PREFIX.length(), PREFIX.length() + 8), DAY));
        } catch (DateTimeParseException e) {
            return Optional.empty();
        }
    }
}
