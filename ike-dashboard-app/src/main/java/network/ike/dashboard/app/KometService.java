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

import java.util.Optional;

/**
 * A tinkar-service that Komet opens over gRPC instead of a knowledge base folder
 * (IKE-Network/ike-issues#1488): the Komet tab's <em>A gRPC service</em>.
 *
 * <p>A Komet from {@value #SINCE} on takes {@code --grpc=<host>:<port>} and opens the service with no
 * picker, as {@code --kb} opens a folder. An older one ignores the argument and shows its picker; the
 * dashboard also passes {@code -Dkomet.grpc.host} and {@code -Dkomet.grpc.port} where the Komet takes
 * options, so choosing <em>Connect to gRPC service</em> there still reaches this address.
 *
 * @param host the host name or address, an IPv6 address without brackets
 * @param port the port
 */
public record KometService(String host, int port) {

    /** The address a new choice starts with. */
    public static final String DEFAULT_HOST = "localhost";

    /** The port komet-grpc-plugin dials when none is named, and tinkar-service's default gRPC port. */
    public static final int DEFAULT_PORT = 9095;

    /**
     * The first Komet version that takes {@code --grpc}: the first build after komet-desktop e145857 landed,
     * 2026-12-18 15:17 UTC, as {@link OpenAs#SINCE} was set. A build made after that time from a main line
     * that does not have the change yet is taken for one that takes the argument, and does not; it shows
     * its picker.
     */
    static final String SINCE = "26.1218.1517";

    /** Komet's argument that names the service ({@code LaunchOptions.Option.GRPC} in komet-desktop). */
    static final String ARGUMENT = "grpc";

    /** komet-grpc-plugin's host override. */
    static final String HOST_PROPERTY = "komet.grpc.host";

    /** komet-grpc-plugin's port override. */
    static final String PORT_PROPERTY = "komet.grpc.port";

    /**
     * Checks the address and the port.
     *
     * @param host the host name or address
     * @param port the port
     */
    public KometService {
        Optional<String> problem = problem(host, port);
        if (problem.isPresent()) {
            throw new IllegalArgumentException(problem.get());
        }
        host = host.strip();
    }

    /**
     * What is wrong with an address and a port as a person typed them, if anything.
     *
     * @param host the address field
     * @param port the port field
     * @return why they name no service; empty when they do
     */
    public static Optional<String> problem(String host, String port) {
        String portText = port == null ? "" : port.strip();
        if (portText.isEmpty()) {
            return Optional.of("Give the gRPC service's port; tinkar-service's is " + DEFAULT_PORT + ".");
        }
        try {
            return problem(host, Integer.parseInt(portText));
        } catch (NumberFormatException e) {
            return Optional.of(portText + " is not a port number.");
        }
    }

    /**
     * The service an address and a port as a person typed them name.
     *
     * @param host the address field
     * @param port the port field
     * @return the service; empty when {@link #problem(String, String)} says why there is none
     */
    public static Optional<KometService> of(String host, String port) {
        return problem(host, port).isPresent() ? Optional.empty()
                : Optional.of(new KometService(host, Integer.parseInt(port.strip())));
    }

    private static Optional<String> problem(String host, int port) {
        String address = host == null ? "" : host.strip();
        if (address.isEmpty()) {
            return Optional.of("Give the gRPC service's address, such as " + DEFAULT_HOST + ".");
        }
        if (address.chars().anyMatch(Character::isWhitespace) || address.contains("/")) {
            return Optional.of(address + " is not an address: give a host name or an IP address alone.");
        }
        if (address.startsWith("[") || address.endsWith("]")) {
            return Optional.of("Give an IPv6 address without brackets.");
        }
        if (port < 1 || port > 65535) {
            return Optional.of(port + " is not a port; a port is 1 to 65535.");
        }
        return Optional.empty();
    }

    /**
     * Whether a Komet takes {@code --grpc}: whether it is {@value #SINCE} or later.
     *
     * @param komet the Komet
     * @return {@code true} when it opens the service with no picker
     */
    static boolean takesArgument(KometInstallation komet) {
        return KometInstallations.compareVersions(komet.version(), SINCE) >= 0;
    }

    /**
     * The service as a person reads it, and as Komet's {@code --grpc} takes it.
     *
     * @return {@code host:port}, an IPv6 address in brackets
     */
    public String text() {
        return (host.contains(":") ? "[" + host + "]" : host) + ":" + port;
    }

    /**
     * The program argument that opens the service in a Komet that takes it.
     *
     * @return {@code --grpc=host:port}
     */
    String argument() {
        return "--" + ARGUMENT + "=" + text();
    }

    /**
     * The JVM options that point komet-grpc-plugin at the service, for the picker of a Komet that does not
     * take the argument.
     *
     * @return {@code -Dkomet.grpc.host=… -Dkomet.grpc.port=…}
     */
    String javaOptions() {
        return "-D" + HOST_PROPERTY + "=" + host + " -D" + PORT_PROPERTY + "=" + port;
    }
}
