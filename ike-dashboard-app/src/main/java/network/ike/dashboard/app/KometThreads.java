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
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * A stack trace of a Komet's threads, taken before the terminate signal (KEC, 2026-12-04: "I think quit
 * should ask if it should send a terminate signal, with an option to include a stack trace in the komet log,
 * or in the dashboard log, or both", and then: "You should be able to identify where komet is writing its
 * logs? And add a stack trace file adjacent to the logs?"; IKE-Network/ike-issues#1438).
 *
 * <p>The stack trace is a file of its own. Beside Komet's logs it is named as Komet names its logs, by the
 * time, {@code <time>-threads.log}, in the folder that Komet's own configuration gives ({@link KometLogs}).
 * In the dashboard's log folder it is {@code komet-threads-<folder>-<time>.log}.
 *
 * <p>The dashboard needs the text of the threads to write the file. It gets it, in this order:
 * <ol>
 * <li>from the JDK's {@code jcmd} beside Komet's own {@code java}, when Komet's runtime has one;</li>
 * <li>from the dashboard's own {@code jcmd}: the program {@value #OWN_TOOL} of an installed dashboard, or
 *     the {@code jcmd} of the JDK the dashboard runs on;</li>
 * <li>where there is neither, from Komet's console output: a Java program writes its threads to its
 *     standard output when it is sent the quit signal, and that output is a file in the dashboard's log
 *     folder for a Komet that the dashboard started.</li>
 * </ol>
 * A Komet that gives the text in none of these ways gets no file, and the dashboard says so.
 *
 * <p>Plain Java, with no JavaFX, so a command takes the threads with no window.
 */
final class KometThreads {

    /** The words a Java program's threads begin with, on the quit signal and from {@code jcmd} alike. */
    static final String HEADING = "Full thread dump";

    /** The start of the name of a stack trace in the dashboard's log folder. */
    static final String FILE_PREFIX = "komet-threads-";

    /** The end of the name of a stack trace beside Komet's logs, after the time, as Komet's own logs end. */
    static final String KOMET_SUFFIX = "-threads.log";

    /** The JDK's {@code jcmd} as a program of an installed dashboard, beside its other programs. */
    static final String OWN_TOOL = "ike-dashboard-jcmd";

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    /** The time as Komet's log configuration writes it in a log's name. */
    private static final DateTimeFormatter KOMET_STAMP = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss,SSS");

    /** How long Komet is given to write its threads, and how long {@code jcmd} may take. */
    private static final Duration PATIENCE = Duration.ofSeconds(8);

    private static final Duration BETWEEN_LOOKS = Duration.ofMillis(200);

    private KometThreads() {
    }

    /** Where a stack trace of Komet's threads goes. */
    enum Where {
        /** No stack trace is taken. */
        NONE("none"),
        /** Komet's own log. */
        KOMET("komet"),
        /** The dashboard's log. */
        DASHBOARD("dashboard"),
        /** Both. */
        BOTH("both");

        private final String word;

        Where(String word) {
            this.word = word;
        }

        /**
         * The word that names the place on the command line.
         *
         * @return such as {@code komet}
         */
        String word() {
            return word;
        }

        /**
         * The place a word names.
         *
         * @param word the word after {@code threads=}
         * @return the place
         * @throws IllegalArgumentException when the word names none
         */
        static Where of(String word) {
            for (Where where : values()) {
                if (where.word.equalsIgnoreCase(word)) {
                    return where;
                }
            }
            throw new IllegalArgumentException("threads=" + word + " is not understood. Write threads=komet,"
                    + " threads=dashboard, threads=both or threads=none.");
        }

        /**
         * The place as the window's choice names it.
         *
         * @return such as {@code In Komet's log}
         */
        String shown() {
            return switch (this) {
                case NONE -> "None";
                case KOMET -> "Beside Komet's logs";
                case DASHBOARD -> "Beside the dashboard's logs";
                case BOTH -> "Beside both";
            };
        }

        boolean komet() {
            return this == KOMET || this == BOTH;
        }

        boolean dashboard() {
            return this == DASHBOARD || this == BOTH;
        }
    }

    /**
     * What taking a stack trace did.
     *
     * @param besideKomet the file beside Komet's logs
     * @param inDashboard the file in the dashboard's log folder
     * @param said        what to tell the person, a sentence or two for each file
     */
    record Taken(Optional<Path> besideKomet, Optional<Path> inDashboard, List<String> said) {

        /** Nothing taken, and nothing to say. */
        static final Taken NOTHING = new Taken(Optional.empty(), Optional.empty(), List.of());

        /**
         * Copies the sentences.
         *
         * @param besideKomet the file beside Komet's logs
         * @param inDashboard the file in the dashboard's log folder
         * @param said        the sentences
         */
        Taken {
            said = List.copyOf(said);
        }
    }

    /**
     * The JDK's {@code jcmd} beside a Komet's {@code java}, which gives a program's threads to whoever asks.
     *
     * @param row the Komet
     * @return the tool, or empty when the Komet's runtime has none, as an installed Komet's has not
     */
    static Optional<Path> jcmd(RunningKomets.Row row) {
        return row.program().map(java -> java.resolveSibling(tool("jcmd"))).filter(Files::isExecutable);
    }

    /**
     * The dashboard's own {@code jcmd}: the program {@value #OWN_TOOL} beside the dashboard's programs when
     * the dashboard is an installed application, or the {@code jcmd} of the JDK it runs on.
     *
     * @return the tool, or empty when the dashboard has none
     */
    static Optional<Path> ownJcmd() {
        Optional<Path> installed = ProcessHandle.current().info().command().map(Path::of)
                .map(program -> program.resolveSibling(tool(OWN_TOOL))).filter(Files::isExecutable);
        return installed.or(() -> Optional.of(Path.of(System.getProperty("java.home"), "bin", tool("jcmd")))
                .filter(Files::isExecutable));
    }

    private static String tool(String name) {
        return OperatingSystem.current() == OperatingSystem.WINDOWS ? name + ".exe" : name;
    }

    /**
     * Takes a stack trace of a Komet's threads, to the places asked for.
     *
     * @param row       the Komet, which is running
     * @param where     the places
     * @param logFolder the dashboard's log folder
     * @return what was taken, with what to tell the person
     * @throws InterruptedException if a wait is interrupted
     */
    static Taken take(RunningKomets.Row row, Where where, Path logFolder) throws InterruptedException {
        if (where == Where.NONE) {
            return Taken.NOTHING;
        }
        List<Path> tools = Stream.concat(jcmd(row).stream(), ownJcmd().stream()).distinct().toList();
        List<String> arguments = ProcessHandle.of(row.pid()).flatMap(process -> process.info().arguments())
                .map(List::of).orElse(List.of());
        // Komet's own system properties, where a tool gives them: its home folder is then read, not assumed.
        java.util.Properties komet = tools.stream().map(tool -> properties(tool, row.pid())).flatMap(Optional::stream)
                .findFirst().orElseGet(java.util.Properties::new);
        return take(row, where, logFolder, tools, KometLogs.folder(row.program(), arguments,
                name -> Optional.ofNullable(komet.getProperty(name))
                        // With no tool, the Komet is taken to run as the person the dashboard runs as.
                        .or(() -> name.equals("user.home") ? Optional.of(System.getProperty("user.home")) : Optional.empty())));
    }

    /**
     * The system properties of a running Java program, from the JDK's own tool.
     *
     * @param jcmd the tool
     * @param pid  the program's process
     * @return the properties, or empty when the tool does not give them
     */
    static Optional<java.util.Properties> properties(Path jcmd, long pid) {
        return answer(jcmd, pid, "VM.system_properties").map(text -> {
            java.util.Properties properties = new java.util.Properties();
            try {
                properties.load(new java.io.StringReader(text));
            } catch (IOException | IllegalArgumentException e) {
                // What could be read of them is kept.
            }
            return properties;
        }).filter(properties -> properties.getProperty("java.version") != null);
    }

    /**
     * Takes a stack trace of a Komet's threads, with the tools that give the dashboard their text and the
     * folder Komet writes its logs in.
     *
     * @param row       the Komet, which is running
     * @param where     the places
     * @param logFolder the dashboard's log folder
     * @param tools     each {@code jcmd} to ask, in order; none when neither runtime has one
     * @param kometLogs the folder Komet writes its logs in, or empty when the dashboard could not read it
     * @return what was taken, with what to tell the person
     * @throws InterruptedException if a wait is interrupted
     */
    static Taken take(RunningKomets.Row row, Where where, Path logFolder, List<Path> tools, Optional<Path> kometLogs)
            throws InterruptedException {
        if (where == Where.NONE) {
            return Taken.NOTHING;
        }
        List<String> said = new ArrayList<>();
        Optional<String> text = tools.stream().map(tool -> ask(tool, row.pid())).flatMap(Optional::stream).findFirst();
        Optional<Written> console = Optional.empty();
        boolean signalled = false;
        if (text.isEmpty()) {
            // No tool gives the text: Komet writes it to its own output on the quit signal, and runs on.
            Map<Path, Long> before = logs(logFolder);
            signalled = quitSignal(row.pid());
            if (signalled) {
                console = written(before);
                text = console.map(Written::text);
            }
        }
        if (text.isEmpty()) {
            said.add("The dashboard could not get what Komet's threads are doing, so it wrote no stack trace. It has no jcmd"
                    + " here, and Komet's runtime has none. " + (signalled
                    ? "Komet was sent the quit signal, on which it writes its threads to its own output, and that output goes"
                    + " to no log that the dashboard can read."
                    : "It could not send Komet the quit signal either."));
            return new Taken(Optional.empty(), Optional.empty(), said);
        }
        String whole = "What the threads of Komet's process " + row.pid() + " were doing, taken by the IKE Dashboard before the"
                + " terminate signal.\n\n" + text.get();
        Optional<Path> besideKomet = Optional.empty();
        boolean inOwnFolder = where.dashboard();
        if (where.komet()) {
            if (kometLogs.isPresent()) {
                try {
                    Files.createDirectories(kometLogs.get());
                    Path file = kometLogs.get().resolve(LocalDateTime.now().format(KOMET_STAMP) + KOMET_SUFFIX);
                    Files.writeString(file, whole, StandardCharsets.UTF_8);
                    besideKomet = Optional.of(file);
                    said.add("A stack trace of Komet's threads is beside Komet's logs: " + file + ".");
                } catch (IOException e) {
                    said.add("The dashboard could not write beside Komet's logs in " + kometLogs.get() + ": " + e.getMessage()
                            + ". The stack trace is in the dashboard's log folder.");
                    inOwnFolder = true;
                }
            } else {
                said.add("The dashboard could not read where this Komet writes its logs. The stack trace is in the dashboard's"
                        + " log folder.");
                inOwnFolder = true;
            }
        }
        Optional<Path> inDashboard = Optional.empty();
        if (inOwnFolder) {
            try {
                inDashboard = Optional.of(write(row, whole, logFolder));
                said.add("A stack trace of Komet's threads is in the dashboard's log folder: " + inDashboard.get() + ".");
            } catch (IOException e) {
                said.add("The dashboard could not write the stack trace in its log folder, " + logFolder + ": " + e.getMessage() + ".");
            }
        }
        console.ifPresent(found -> said.add("The text is what Komet wrote to its own output, " + found.log()
                + ", on the quit signal, because neither runtime has a jcmd here."));
        return new Taken(besideKomet, inDashboard, said);
    }

    /** Komet's threads as it wrote them to a log of its own. */
    private record Written(Path log, String text) {
    }

    /** The text of a program's threads from the JDK's own tool, or empty when the tool does not give it. */
    private static Optional<String> ask(Path jcmd, long pid) {
        return answer(jcmd, pid, "Thread.print").filter(text -> text.contains(HEADING));
    }

    /** What the JDK's own tool answers about a program, or empty when it gives no answer. */
    private static Optional<String> answer(Path jcmd, long pid, String question) {
        try {
            Path out = Files.createTempFile("ike-dashboard-threads", ".txt");
            try {
                // Only what the tool prints as its answer: what a runtime says about itself on the side is left out.
                Process tool = new ProcessBuilder(jcmd.toString(), Long.toString(pid), question)
                        .redirectError(ProcessBuilder.Redirect.DISCARD).redirectOutput(out.toFile()).start();
                tool.getOutputStream().close();
                if (!tool.waitFor(PATIENCE.toMillis(), TimeUnit.MILLISECONDS)) {
                    tool.destroyForcibly();              // the dashboard's own process; Komet is not touched
                    return Optional.empty();
                }
                String text = Files.readString(out, StandardCharsets.UTF_8);
                return tool.exitValue() == 0 ? Optional.of(text) : Optional.empty();
            } finally {
                Files.deleteIfExists(out);
            }
        } catch (IOException e) {
            return Optional.empty();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }

    /**
     * Sends the quit signal, on which a Java program writes its threads to its standard output and runs on.
     * There is no such signal on Windows.
     */
    private static boolean quitSignal(long pid) throws InterruptedException {
        if (OperatingSystem.current() == OperatingSystem.WINDOWS) {
            return false;
        }
        Path kill = Stream.of(Path.of("/bin/kill"), Path.of("/usr/bin/kill")).filter(Files::isExecutable).findFirst()
                .orElse(Path.of("kill"));
        try {
            Process signal = new ProcessBuilder(kill.toString(), "-QUIT", Long.toString(pid))
                    .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            return signal.waitFor(PATIENCE.toMillis(), TimeUnit.MILLISECONDS) && signal.exitValue() == 0;
        } catch (IOException e) {
            return false;
        }
    }

    /** The logs of Komets in the dashboard's log folder, each with its size now. */
    private static Map<Path, Long> logs(Path logFolder) {
        Map<Path, Long> sizes = new LinkedHashMap<>();
        if (!Files.isDirectory(logFolder)) {
            return sizes;
        }
        try (Stream<Path> files = Files.list(logFolder)) {
            for (Path file : files.filter(KometThreads::kometLog).toList()) {
                sizes.put(file, Files.size(file));
            }
        } catch (IOException e) {
            // A folder that cannot be read has no log the dashboard can find the threads in.
        }
        return sizes;
    }

    /** Whether a file is the log of a Komet that the dashboard started, by the name the launch gives it. */
    private static boolean kometLog(Path file) {
        String name = file.getFileName().toString();
        return name.startsWith("komet-") && name.endsWith(".log") && !name.startsWith(FILE_PREFIX)
                && Files.isRegularFile(file);
    }

    /**
     * The log that grew by a program's threads since the sizes were read, once it has stopped growing, with
     * the text it grew by from the threads' heading on.
     */
    private static Optional<Written> written(Map<Path, Long> before) throws InterruptedException {
        Instant end = Instant.now().plus(PATIENCE);
        Path found = null;
        long size = -1;
        while (Instant.now().isBefore(end)) {
            if (found == null) {
                for (Map.Entry<Path, Long> log : before.entrySet()) {
                    if (grown(log.getKey(), log.getValue()).filter(text -> text.contains(HEADING)).isPresent()) {
                        found = log.getKey();
                        break;
                    }
                }
            } else {
                long now = sizeOf(found);
                if (now == size) {
                    break;                               // the whole of it is written
                }
                size = now;
            }
            Thread.sleep(BETWEEN_LOOKS.toMillis());
        }
        if (found == null) {
            return Optional.empty();
        }
        Path log = found;
        return grown(log, before.get(log)).map(text -> new Written(log, text.substring(headingLine(text))));
    }

    /** Where the line before the threads' heading starts: the time the program wrote them. */
    private static int headingLine(String text) {
        int heading = text.indexOf(HEADING);
        int line = text.lastIndexOf('\n', Math.max(0, heading - 2));
        return line < 0 ? 0 : line + 1;
    }

    private static long sizeOf(Path file) {
        try {
            return Files.size(file);
        } catch (IOException e) {
            return -1;
        }
    }

    /** What a file has gained since it had a size. */
    private static Optional<String> grown(Path file, long from) {
        try (SeekableByteChannel channel = Files.newByteChannel(file)) {
            long size = channel.size();
            if (size <= from) {
                return Optional.empty();
            }
            ByteBuffer bytes = ByteBuffer.allocate((int) Math.min(size - from, 16L * 1024 * 1024));
            channel.position(from);
            while (bytes.hasRemaining() && channel.read(bytes) > 0) {
                // read on until the buffer is full or the file ends
            }
            return Optional.of(new String(bytes.array(), 0, bytes.position(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    /** Writes the stack trace to a file in the dashboard's log folder. */
    private static Path write(RunningKomets.Row row, String whole, Path logFolder) throws IOException {
        Files.createDirectories(logFolder);
        String of = row.folder().map(folder -> folder.getFileName().toString()).orElse("process-" + row.pid());
        Path file = logFolder.resolve(FILE_PREFIX + of + "-" + LocalDateTime.now().format(STAMP) + ".log");
        Files.writeString(file, whole, StandardCharsets.UTF_8);
        return file;
    }
}
