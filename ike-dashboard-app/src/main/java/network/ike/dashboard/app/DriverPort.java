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
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * The port of Komet's UI driver (KEC, 2026-12-03, addition 5 of decision 25 of the
 * {@code dev-ike-dashboard} topic; IKE-Network/ike-issues#1429). With the UI driver a session presses a
 * button in a running Komet and takes a picture of a window, through a port that only programs on the same
 * computer can reach. The dashboard asks the operating system for a port that no other program has,
 * passes it to Komet as the system property {@value RunningKomets#DRIVER_PORT_PROPERTY} on Komet's command
 * line, and shows it in the reply of {@code open} and in the Running list.
 *
 * <p>A Komet that has no UI driver ignores the property. So the dashboard never says a driver is there
 * because it gave a port: it says so when something answers on the port, and it says that nothing answers
 * when nothing does. It sends no command to the driver. A request from the dashboard or from a link reaches
 * Komet through the request inbox, never through the driver.
 *
 * <p>Plain Java, with no JavaFX, so a command gives a port with no window.
 */
final class DriverPort {

    /** How long a Komet that was given a port is waited for, until its driver answers. */
    static final Duration PATIENCE = Duration.ofSeconds(30);

    /** How long one try to reach the port may take. The port is on this computer, so an answer is quick. */
    private static final int REACH_MILLIS = 300;

    private static final Duration BETWEEN_TRIES = Duration.ofMillis(250);

    private DriverPort() {
    }

    /** What became of the wait for a driver. */
    enum Answer {
        /** Something answers on the port. */
        ANSWERS,
        /** Nothing answered within the wait, and Komet is running. */
        SILENT,
        /** Komet ended before anything answered. */
        KOMET_ENDED
    }

    /**
     * A port that no other program has, on the address that only programs on this computer can reach. The
     * operating system chooses it. It is free at this moment, and the dashboard passes the number on at once.
     *
     * @return the port
     * @throws IOException if the operating system gives none
     */
    static int free() throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return socket.getLocalPort();
        }
    }

    /**
     * The option that gives Komet its driver port.
     *
     * @param port the port
     * @return the option, as Komet's command line has it
     */
    static String option(int port) {
        return "-D" + RunningKomets.DRIVER_PORT_PROPERTY + "=" + port;
    }

    /**
     * Whether something answers on a port of this computer. The port is opened and closed, and nothing is
     * sent through it.
     *
     * @param port the port
     * @return {@code true} when a program on this computer takes a connection on it
     */
    static boolean answers(int port) {
        for (String address : List.of("127.0.0.1", "::1")) {
            try (Socket socket = new Socket()) {
                socket.connect(new InetSocketAddress(InetAddress.getByName(address), port), REACH_MILLIS);
                return true;
            } catch (IOException | IllegalArgumentException e) {
                // Nothing on this address; the other is tried.
            }
        }
        return false;
    }

    /**
     * Waits until something answers on the port a Komet was given, or the Komet ends, or the wait is over.
     *
     * @param port     the port
     * @param patience how long to wait
     * @param running  whether the Komet is still running
     * @return what became of the wait
     * @throws InterruptedException if the wait is interrupted
     */
    static Answer await(int port, Duration patience, BooleanSupplier running) throws InterruptedException {
        Instant end = Instant.now().plus(patience);
        while (true) {
            if (answers(port)) {
                return Answer.ANSWERS;
            }
            if (!running.getAsBoolean()) {
                return Answer.KOMET_ENDED;
            }
            if (!Instant.now().isBefore(end)) {
                return Answer.SILENT;
            }
            Thread.sleep(BETWEEN_TRIES.toMillis());
        }
    }

    /**
     * What a wait for a driver found, for a person.
     *
     * @param answer   what became of the wait
     * @param port     the port
     * @param patience how long was waited
     * @param version  the Komet's version
     * @return one or more sentences
     */
    static String said(Answer answer, int port, Duration patience, String version) {
        long seconds = Math.max(1, patience.toSeconds());
        return switch (answer) {
            case ANSWERS -> "A UI driver answers on port " + port + ".";
            case SILENT -> "No UI driver answers on port " + port + " after " + seconds + (seconds == 1 ? " second" : " seconds")
                    + ". Komet " + version + " may have no UI driver. A Komet that has none ignores the port.";
            case KOMET_ENDED -> "Komet ended before a UI driver answered on port " + port + ". Its log says why.";
        };
    }

    /**
     * What a row of the Running list shows for a driver port: the number, and that nothing answers on it
     * when nothing does.
     *
     * @param port    the port on the Komet's command line
     * @param answers whether something answers on it
     * @return such as {@code 47790} or {@code 47790, no answer}
     */
    static String shown(int port, boolean answers) {
        return port + (answers ? "" : ", no answer");
    }
}
