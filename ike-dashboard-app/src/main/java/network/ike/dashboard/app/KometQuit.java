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
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Quit for a Komet that is running (KEC, 2026-12-03, addition 3 of decision 25 of the
 * {@code dev-ike-dashboard} topic, and 2026-12-04: "Implement the rest of items for the dashboard
 * including quit"; IKE-Network/ike-issues#1427): on a row of the window's Running list, and as the command
 * {@code quit}.
 *
 * <p>The dashboard <em>asks</em> a Komet to quit, as the Dock's Quit asks an application. Komet then runs
 * its own Quit, which saves its journals and their windows before it closes the knowledge base. The
 * dashboard never sends a terminate signal. That was tried on 2026-12-04 on a copy of a knowledge base: a
 * Komet ended by the signal closed its knowledge base whole, and a journal made in that session was not
 * listed afterwards. The same Komet, asked, kept the journal and reopened it with its window.
 *
 * <p>A Komet that is showing a question in a window of its own does not quit until the question is
 * answered. The dashboard waits a set time, says that the Komet is still running, and sends nothing more.
 *
 * <p>A link is only ever a request to show something, so nothing a link asks for reaches this class.
 *
 * <p>Plain Java, with no JavaFX, so a command asks with no window.
 */
final class KometQuit {

    /** How long a Komet that was asked to quit is waited for. Asked on 2026-12-04, a Komet ended in two seconds. */
    static final Duration WAIT = Duration.ofSeconds(30);

    /** How long the system's own program may take to pass the request on. */
    private static final Duration ASKING = Duration.ofSeconds(15);

    /**
     * The request, in the language of macOS's script runner: the application with the process whose number
     * is the first argument is asked to quit, as the Dock asks.
     */
    private static final String REQUEST = "ObjC.import(\"AppKit\"); function run(argv) {"
            + " var app = $.NSRunningApplication.runningApplicationWithProcessIdentifier(parseInt(argv[0], 10));"
            + " if (app.isNil()) { return \"none\"; }"
            + " return app.terminate ? \"asked\" : \"refused\"; }";

    private KometQuit() {
    }

    /** What became of a request to an application to quit. */
    enum Asked {
        /** The system passed the request to the application. */
        ASKED,
        /** The system lists no application with that process, so there was nothing to ask. */
        NOT_AN_APPLICATION,
        /** The request could not be made. */
        FAILED
    }

    /** Asks an application to quit, as its own Quit does. It sends no signal. */
    @FunctionalInterface
    interface Asker {

        /**
         * Asks the application with a process to quit.
         *
         * @param pid the process
         * @return what became of the request
         * @throws IOException          if the request cannot be made
         * @throws InterruptedException if the wait for the request is interrupted
         */
        Asked ask(long pid) throws IOException, InterruptedException;
    }

    /**
     * How a Komet is asked to quit on this system, and how long it is waited for.
     *
     * @param asker    asks; empty on a system where the dashboard has no way to ask
     * @param patience how long a Komet that was asked is waited for
     */
    record Means(Optional<Asker> asker, Duration patience) {

        /**
         * The means on the system the dashboard runs on.
         *
         * @return macOS's own request, and {@link #WAIT}; no way to ask anywhere else
         */
        static Means current() {
            return new Means(OperatingSystem.current() == OperatingSystem.MAC
                    ? Optional.of(KometQuit::askThroughMacOs) : Optional.empty(), WAIT);
        }
    }

    /** How a request to quit ended. */
    enum State {
        /** The Komet was asked and has ended. */
        ENDED,
        /** The Komet was asked and is still running. */
        STILL_RUNNING,
        /** The Komet was not asked. */
        REFUSED
    }

    /**
     * How a request to quit ended, with what to tell the person.
     *
     * @param state how it ended
     * @param text  one or more sentences for a person
     */
    record Outcome(State state, String text) {
    }

    /**
     * Asks a Komet of the Running list to quit and waits for it to end.
     *
     * @param row    the Komet, as the Running list read it
     * @param folder the folder it has open, as a person reads it ({@link RunningKomets.Row#folderText})
     * @param means  how a Komet is asked, and how long it is waited for
     * @return how it ended
     * @throws InterruptedException if the wait is interrupted
     */
    static Outcome quit(RunningKomets.Row row, String folder, Means means) throws InterruptedException {
        String named = named(row, folder);
        Optional<ProcessHandle> process = ProcessHandle.of(row.pid()).filter(ProcessHandle::isAlive)
                // A process number is used again: the one read into the row started when the row says.
                .filter(handle -> row.started().isEmpty() || handle.info().startInstant().equals(row.started()));
        if (process.isEmpty()) {
            return new Outcome(State.REFUSED, "Process " + row.pid() + " is not a Komet that is running. It may have quit already.");
        }
        if (means.asker().isEmpty()) {
            return new Outcome(State.REFUSED, "The dashboard asks a Komet to quit through macOS. On this system, quit "
                    + named + " in its own window.");
        }
        Asked asked;
        try {
            asked = means.asker().get().ask(row.pid());
        } catch (IOException e) {
            return new Outcome(State.REFUSED, "Could not ask " + named + " to quit: " + e.getMessage()
                    + ". Quit it in its own window.");
        }
        switch (asked) {
            case NOT_AN_APPLICATION -> {
                return new Outcome(State.REFUSED, "The system does not list " + named
                        + " as an application, so it cannot be asked to quit. Quit it in its own window.");
            }
            case FAILED -> {
                return new Outcome(State.REFUSED, "Could not ask " + named + " to quit. Quit it in its own window.");
            }
            case ASKED -> {
            }
        }
        try {
            process.get().onExit().get(means.patience().toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            return new Outcome(State.STILL_RUNNING, "Asked " + named + " to quit. It is still running after "
                    + seconds(means.patience()) + ". It may be showing a question in a window of its own, and it quits when"
                    + " that is answered. Nothing more was sent.");
        } catch (ExecutionException e) {
            // The wait itself failed; whether the process ended is read below.
        }
        return process.get().isAlive()
                ? new Outcome(State.STILL_RUNNING, "Asked " + named + " to quit. It is still running. Nothing more was sent.")
                : new Outcome(State.ENDED, "Quit " + named + ". It was asked to quit as its own Quit does, and it ended.");
    }

    /**
     * A Komet of the Running list as a sentence names it.
     *
     * @param row    the Komet
     * @param folder the folder it has open, as a person reads it
     * @return such as {@code Komet 26.1203.1802 on pizza-trial, process 67184}
     */
    static String named(RunningKomets.Row row, String folder) {
        // The version alone: that a Komet was built on this computer is said in the list, and not in every sentence.
        return row.komet().map(komet -> "Komet " + komet.version()).orElseGet(row::kometText)
                + (row.folder().isPresent() ? " on " + folder : "") + ", process " + row.pid();
    }

    /**
     * What the window says before it asks a Komet to quit, and what a command's reader should know: what a
     * Quit keeps and what it does not, as the trial of 2026-12-04 found.
     *
     * @return the sentences
     */
    static String whatAQuitDoes() {
        return "Komet is asked to quit, as its own Quit does. It saves its journals and their windows, and it closes"
                + " the knowledge base. Text that is typed into a form and not submitted is lost. If Komet is showing a"
                + " question in a window of its own, it quits when that is answered.";
    }

    private static String seconds(Duration wait) {
        long seconds = Math.max(1, wait.toSeconds());
        return seconds + (seconds == 1 ? " second" : " seconds");
    }

    /**
     * Asks through macOS's script runner, which passes the request the Dock's Quit passes. The runner is
     * given the process number as an argument and no text of the dashboard's making.
     */
    private static Asked askThroughMacOs(long pid) throws IOException, InterruptedException {
        Process runner = new ProcessBuilder(Path.of("/usr/bin/osascript").toString(), "-l", "JavaScript", "-e", REQUEST,
                Long.toString(pid)).redirectErrorStream(true).start();
        runner.getOutputStream().close();
        if (!runner.waitFor(ASKING.toMillis(), TimeUnit.MILLISECONDS)) {
            // The runner is the dashboard's own process; the Komet is never ended this way.
            runner.destroyForcibly();
            return Asked.FAILED;
        }
        String reply = new String(runner.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
        if (runner.exitValue() != 0) {
            return Asked.FAILED;
        }
        return switch (reply) {
            case "asked" -> Asked.ASKED;
            case "none" -> Asked.NOT_AN_APPLICATION;
            default -> Asked.FAILED;
        };
    }
}
