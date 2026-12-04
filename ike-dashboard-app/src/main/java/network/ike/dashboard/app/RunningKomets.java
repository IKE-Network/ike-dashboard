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

import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The Komets that are running on this computer (KEC, 2026-12-03, addition 3 of decision 25 of the
 * {@code dev-ike-dashboard} topic; IKE-Network/ike-issues#1425): for each, the folder it has open, its
 * version, the time it started, its memory, its process, its driver port when it has one, and what it
 * was started for. The window's Running list and the command {@code running} show the same rows.
 *
 * <p>The rows are made from the computer's list of processes, with no change to Komet: a Komet is found
 * as the memory budget finds one ({@link HeapSizing#claim}), and everything a row shows is read from the
 * process and its command line. The holder record of decision 8 is not replaced. The list of processes
 * is used until Komet writes that record.
 *
 * <p>What a Komet was started for is a few words given to the command {@code open}. They reach Komet as
 * a system property on its own command line, {@value #PURPOSE_PROPERTY}, so a later command finds them
 * in the list of processes and the dashboard keeps no file of its own. Komet's launcher splits its
 * options at spaces, so the words are joined as a web address joins them.
 *
 * <p>Plain Java, with no JavaFX, so a command lists the Komets with no window.
 */
final class RunningKomets {

    /** The system property a launch gives Komet with what it was started for, its words joined. */
    static final String PURPOSE_PROPERTY = "ike.started.for";

    /** The system property the UI driver takes its port from. */
    static final String DRIVER_PORT_PROPERTY = "driver.port";

    /**
     * What a row shows for a Komet whose command line names no folder. Such a Komet asks for one in a
     * window of its own, and the list of processes does not say which it opened.
     */
    static final String NO_FOLDER = "not given at its start";

    /** The most characters of what a Komet was started for: a few words, not a paragraph. */
    static final int PURPOSE_LENGTH = 80;

    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private RunningKomets() {
    }

    /**
     * One Komet that is running.
     *
     * @param claim      its process, the folder its command line names, and the memory it claims
     * @param komet      the installed Komet it was started from, when it is one of them
     * @param program    the program of its process, when the operating system gives it
     * @param started    when its process started, when the operating system gives it
     * @param driverPort the port its UI driver was given, when its command line gives one
     * @param purpose    what it was started for, when its command line says
     */
    record Row(HeapSizing.Running claim, Optional<KometInstallation> komet, Optional<Path> program,
               Optional<Instant> started, Optional<Integer> driverPort, Optional<String> purpose) {

        /**
         * Its process.
         *
         * @return the number the operating system gives the process
         */
        long pid() {
            return claim.pid();
        }

        /**
         * The folder it has open.
         *
         * @return the folder its command line names, or empty when it names none
         */
        Optional<Path> folder() {
            return claim.store();
        }

        /**
         * The folder as a person reads it: its name when it is in the knowledge-base folder, where a
         * command takes it by that name, and its whole path anywhere else.
         *
         * @param solor the knowledge-base folder
         * @return the text; {@value #NO_FOLDER} for a Komet that was started with no folder
         */
        String folderText(Path solor) {
            return folder().map(folder -> {
                Path absolute = folder.toAbsolutePath().normalize();
                return solor.toAbsolutePath().normalize().equals(absolute.getParent())
                        ? absolute.getFileName().toString() : absolute.toString();
            }).orElse(NO_FOLDER);
        }

        /**
         * Its version as a list names it.
         *
         * @return such as {@code Komet 26.1203.1802}, or {@code Komet 26.1203.1802, built on this computer};
         *         for a Komet that was started from somewhere else, that it is not installed
         */
        String kometText() {
            return komet.map(KometInstallation::label).orElse("a Komet that is not installed");
        }

        /**
         * Its version alone, for a column whose heading says Komet.
         *
         * @return such as {@code 26.1203.1802}, or {@code 26.1203.1802, built on this computer}; for a Komet
         *         that was started from somewhere else, {@code not installed}
         */
        String versionText() {
            return komet.map(installed -> installed.version()
                    + (installed.builtHere() ? ", " + KometInstallation.BUILT_HERE_LABEL : "")).orElse("not installed");
        }

        /**
         * When it started, to the minute.
         *
         * @param zone the time zone the person reads it in
         * @return such as {@code 2026-12-04 07:15}, or empty text when the operating system does not say
         */
        String startedText(ZoneId zone) {
            return started.map(when -> WHEN.withZone(zone).format(when)).orElse("");
        }

        /**
         * The memory it claims: the most its heap can grow to, and its cache beside the heap.
         *
         * @return such as {@code 8 GB heap, 1 GB cache}
         */
        String memoryText() {
            return new HeapSizing.Need(claim.heap(), claim.cache()).text();
        }

        /**
         * The row as one line of the command {@code running}: every part with the word that says what it
         * is, in the order the window's columns have.
         *
         * @param folder the folder as a person reads it ({@link #folderText})
         * @param zone   the time zone the person reads the start in
         * @return the line
         */
        String line(String folder, ZoneId zone) {
            return line(folder, zone, port -> true);
        }

        /**
         * The row as one line of the command {@code running}, which says of a driver port whether something
         * answers on it: a Komet that has no UI driver ignores the port it was given ({@link DriverPort}).
         *
         * @param folder        the folder as a person reads it ({@link #folderText})
         * @param zone          the time zone the person reads the start in
         * @param driverAnswers whether something answers on a port
         * @return the line
         */
        String line(String folder, ZoneId zone, java.util.function.IntPredicate driverAnswers) {
            List<String> parts = new ArrayList<>();
            parts.add(folder);
            parts.add(kometText() + (komet.isEmpty() ? program.map(path -> " (" + path + ")").orElse("") : ""));
            started.ifPresent(when -> parts.add("started " + startedText(zone)));
            parts.add(memoryText());
            parts.add("process " + pid());
            driverPort.ifPresent(port -> parts.add("driver port " + DriverPort.shown(port, driverAnswers.test(port))));
            purpose.ifPresent(words -> parts.add("for: " + words));
            return String.join("  ", parts);
        }
    }

    /**
     * The Komets running on this computer now, the one that started first at the head.
     *
     * @param komets the Komets installed, which give a running Komet its version
     * @return the rows; none where the operating system gives no command line of another process, as on
     *         Windows, unless the Komet is an application bundle
     */
    static List<Row> current(List<KometInstallation> komets) {
        long physical = HeapSizing.physicalMemory();
        List<Path> bundles = HeapSizing.fixedHeapLaunchers(komets);
        long self = ProcessHandle.current().pid();
        List<Row> rows = new ArrayList<>();
        ProcessHandle.allProcesses().filter(process -> process.pid() != self).forEach(process -> {
            ProcessHandle.Info info = process.info();
            List<String> arguments = info.arguments().map(List::of).orElse(List.of());
            HeapSizing.claim(process.pid(), info.command(), arguments, bundles, physical)
                    .ifPresent(claim -> rows.add(row(claim, info.command(), arguments, info.startInstant(), komets)));
        });
        rows.sort(Comparator.comparing((Row row) -> row.started().orElse(Instant.MAX)).thenComparingLong(Row::pid));
        return List.copyOf(rows);
    }

    /**
     * A row from what the operating system gives of a Komet's process.
     *
     * @param claim     its process, its folder and its memory ({@link HeapSizing#claim})
     * @param command   the program of the process, when the operating system gives it
     * @param arguments its arguments
     * @param started   when it started, when the operating system gives it
     * @param komets    the Komets installed
     * @return the row
     */
    static Row row(HeapSizing.Running claim, Optional<String> command, List<String> arguments, Optional<Instant> started,
                   List<KometInstallation> komets) {
        Optional<Path> program = command.map(Path::of);
        // A Komet is the installed one whose folder its program is in, as a Komet is found to be running
        // before it is moved to the Trash.
        Optional<KometInstallation> komet = program.map(path -> path.toAbsolutePath().normalize())
                .flatMap(path -> komets.stream().filter(installed -> path.startsWith(installed.bundle().toAbsolutePath().normalize()))
                        .max(Comparator.comparingInt(installed -> installed.bundle().toAbsolutePath().normalize().getNameCount())));
        Optional<Integer> driverPort = HeapSizing.argument(arguments, "-D" + DRIVER_PORT_PROPERTY + "=").flatMap(port -> {
            try {
                return Optional.of(Integer.parseInt(port));
            } catch (NumberFormatException e) {
                return Optional.empty();
            }
        });
        Optional<String> purpose = HeapSizing.argument(arguments, "-D" + PURPOSE_PROPERTY + "=")
                .map(RunningKomets::words).filter(words -> !words.isEmpty());
        return new Row(claim, komet, program, started, driverPort, purpose);
    }

    /**
     * What the command {@code running} prints: how many Komets are running, then a line for each.
     *
     * @param rows  the Komets
     * @param solor the knowledge-base folder
     * @param zone  the time zone the person reads the starts in
     * @return the lines
     */
    static List<String> lines(List<Row> rows, Path solor, ZoneId zone) {
        return lines(rows, solor, zone, port -> true);
    }

    /**
     * What the command {@code running} prints, with whether something answers on each driver port.
     *
     * @param rows          the Komets
     * @param solor         the knowledge-base folder
     * @param zone          the time zone the person reads the starts in
     * @param driverAnswers whether something answers on a port ({@link DriverPort#answers})
     * @return the lines
     */
    static List<String> lines(List<Row> rows, Path solor, ZoneId zone, java.util.function.IntPredicate driverAnswers) {
        List<String> lines = new ArrayList<>();
        lines.add(heading(rows.size()));
        rows.forEach(row -> lines.add(row.line(row.folderText(solor), zone, driverAnswers)));
        return lines;
    }

    /**
     * How many Komets are running, as a sentence without its full stop.
     *
     * @param count the number
     * @return such as {@code No Komet is running} or {@code 2 Komets are running}
     */
    static String heading(int count) {
        return count == 0 ? "No Komet is running" : count == 1 ? "1 Komet is running" : count + " Komets are running";
    }

    /**
     * What a person gave as what a Komet is started for, made ready to keep: its spaces and line ends
     * each made one space.
     *
     * @param given the words as they were given
     * @return the words, or empty when there are none
     * @throws IllegalArgumentException when they are more than {@value #PURPOSE_LENGTH} characters
     */
    static Optional<String> purpose(String given) {
        String words = given.strip().replaceAll("\\s+", " ");
        if (words.length() > PURPOSE_LENGTH) {
            throw new IllegalArgumentException("for= takes a few words, " + PURPOSE_LENGTH + " characters at most. These are "
                    + words.length() + ".");
        }
        return words.isEmpty() ? Optional.empty() : Optional.of(words);
    }

    /**
     * The option that gives Komet what it was started for. Komet's launcher splits its options at spaces
     * and passes them through a shell, so the words are joined as a web address joins them: a space is
     * {@code +}, and every character a shell could read as its own is written as its number.
     *
     * @param words what the Komet is started for
     * @return the option, one word with no space in it
     */
    static String option(String words) {
        return "-D" + PURPOSE_PROPERTY + "=" + URLEncoder.encode(words, StandardCharsets.UTF_8).replace("*", "%2A");
    }

    /** The words an option's value was made from; the value itself when it was not joined that way. */
    private static String words(String value) {
        try {
            return URLDecoder.decode(value, StandardCharsets.UTF_8).strip();
        } catch (IllegalArgumentException e) {
            return value.strip();
        }
    }

    /**
     * The variables of a launch, with what the Komet is started for added to its options.
     *
     * @param environment the variables that size its memory ({@link HeapSizing.Plan#environment})
     * @param words       what the Komet is started for
     * @return the variables, with the option at the end of {@value HeapSizing#JAVA_OPTS_VARIABLE}
     */
    static Map<String, String> with(Map<String, String> environment, String words) {
        return withOption(environment, option(words));
    }

    /**
     * The variables of a launch, with one more option for Komet's command line.
     *
     * @param environment the variables of the launch
     * @param option      the option, one word with no space in it
     * @return the variables, with the option at the end of {@value HeapSizing#JAVA_OPTS_VARIABLE}
     */
    static Map<String, String> withOption(Map<String, String> environment, String option) {
        Map<String, String> variables = new LinkedHashMap<>(environment);
        variables.merge(HeapSizing.JAVA_OPTS_VARIABLE, option, (options, added) -> options + " " + added);
        return variables;
    }
}
