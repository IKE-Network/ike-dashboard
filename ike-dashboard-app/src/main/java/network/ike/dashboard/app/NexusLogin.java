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

import network.ike.dashboard.download.Credentials;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.prefs.BackingStoreException;
import java.util.prefs.Preferences;

/**
 * The Nexus login the person gave the dashboard in its window (IKE-Network/ike-issues#1484), and the check
 * that Nexus accepts it.
 *
 * <p>The login is kept in the dashboard's user preferences, in a node of its own for each server id, the way
 * Komet keeps the Anthropic API key in its user preferences (KEC, 2026-12-16). Like that key it is readable by
 * anyone who can read the person's preferences on that computer: kept for ease of first use, not as a secret
 * store. A login kept here is used before the {@code <server>} entry of the same id in {@code ~/.m2/settings.xml},
 * so signing in again after Nexus refused an older login takes effect; with none kept, {@code settings.xml} is
 * read as before.
 */
public final class NexusLogin {

    /** How long the check waits for Nexus. */
    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    /** The user name, in a server's node. */
    static final String USERNAME = "username";

    /** The password, in a server's node. */
    static final String PASSWORD = "password";

    private NexusLogin() {
    }

    /** What Nexus said of a login. */
    public enum Answer {
        /** It answered the search: the login works. */
        ACCEPTED,
        /** It refused the user name and password. */
        REFUSED,
        /** It refuses the login for a while, after too many wrong passwords. */
        LOCKED,
        /** It answered nothing that says whether the login works: offline, or an error of its own. */
        NO_ANSWER
    }

    /**
     * What is wrong with the dashboard's Nexus login, for the notice that asks the person to sign in.
     */
    public enum Problem {
        /** There is no login, in the dashboard or in {@code settings.xml}. */
        MISSING,
        /** Nexus refused the login there is. */
        REFUSED,
        /** Nexus refuses the login for a while, after too many wrong passwords. */
        LOCKED
    }

    /**
     * What a check found.
     *
     * @param answer what Nexus said
     * @param detail what to tell the person, a sentence
     */
    public record Checked(Answer answer, String detail) {
    }

    /**
     * The node a server's login is kept in.
     *
     * @param preferences the dashboard's preferences
     * @param serverId    the server id, such as {@code ike-restricted}
     * @return the node
     */
    static Preferences node(DashboardPreferences preferences, String serverId) {
        return preferences.node(DashboardPreferences.Node.NEXUS_LOGINS).node(serverId);
    }

    /**
     * The login kept for a server.
     *
     * @param preferences the dashboard's preferences
     * @param serverId    the server id
     * @return the login, or empty when none is kept
     */
    public static Optional<Credentials> saved(DashboardPreferences preferences, String serverId) {
        // Reading never makes the node: a forgotten login leaves nothing behind.
        Preferences logins = preferences.node(DashboardPreferences.Node.NEXUS_LOGINS);
        try {
            if (!logins.nodeExists(serverId)) {
                return Optional.empty();
            }
        } catch (BackingStoreException e) {
            return Optional.empty();
        }
        Preferences node = logins.node(serverId);
        String username = node.get(USERNAME, "");
        String password = node.get(PASSWORD, "");
        if (username.isBlank() || password.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new Credentials(username, password.toCharArray()));
    }

    /**
     * Keeps a login for a server, replacing the one kept before.
     *
     * @param preferences the dashboard's preferences
     * @param serverId    the server id
     * @param login       the login
     * @throws BackingStoreException if the preferences cannot be written
     */
    public static void save(DashboardPreferences preferences, String serverId, Credentials login)
            throws BackingStoreException {
        Preferences node = node(preferences, serverId);
        node.put(USERNAME, login.username().strip());
        node.put(PASSWORD, new String(login.password()));
        node.flush();
    }

    /**
     * Forgets the login kept for a server. Nothing else is touched: a {@code settings.xml} login stays.
     *
     * @param preferences the dashboard's preferences
     * @param serverId    the server id
     * @throws BackingStoreException if the preferences cannot be written
     */
    public static void forget(DashboardPreferences preferences, String serverId) throws BackingStoreException {
        Preferences node = node(preferences, serverId);
        node.removeNode();
        preferences.node(DashboardPreferences.Node.NEXUS_LOGINS).flush();
    }

    /**
     * The access to a repository: the login kept in the dashboard when there is one, else the one in
     * {@code settings.xml}.
     *
     * @param saved      the login kept in the dashboard, if any
     * @param fromSettings the access {@code settings.xml} gives
     * @return the access
     */
    static RepositoryAccess preferSaved(Optional<Credentials> saved, RepositoryAccess fromSettings) {
        return saved.map(login -> new RepositoryAccess(fromSettings.url(), fromSettings.serverId(), Optional.of(login)))
                .orElse(fromSettings);
    }

    /**
     * Asks Nexus whether a login works: a search limited to the repository, which Nexus answers only for a
     * person who may read it.
     *
     * @param http          the client
     * @param repositoryUrl the repository's base URL
     * @param login         the login
     * @return what Nexus said
     * @throws InterruptedException if interrupted while waiting
     */
    public static Checked check(HttpClient http, String repositoryUrl, Credentials login) throws InterruptedException {
        Map<String, String> query = new LinkedHashMap<>();
        NexusCatalog.repositoryName(repositoryUrl).ifPresent(name -> query.put("repository", name));
        query.put("maven.extension", "zip");
        query.put("maven.classifier", "rkb");
        URI uri = NexusCatalog.searchUri(repositoryUrl, query);
        HttpRequest request = HttpRequest.newBuilder(uri).timeout(TIMEOUT).GET()
                .header("Authorization", NewerBuildCheck.basic(login)).build();
        try {
            HttpResponse<Void> response = http.send(request, HttpResponse.BodyHandlers.discarding());
            return answer(response.statusCode());
        } catch (IOException e) {
            return new Checked(Answer.NO_ANSWER, "Could not reach Nexus: " + e.getMessage());
        }
    }

    /**
     * What a status code of Nexus's search says of the login that asked. Nexus answers 401 to a wrong user
     * name or password, 403 to a login that may not read the repository, and 429 once it has stopped accepting
     * a login after too many wrong passwords.
     *
     * @param status the status code
     * @return what it says
     */
    static Checked answer(int status) {
        return switch (status) {
            case 200 -> new Checked(Answer.ACCEPTED, "Nexus accepted the login.");
            case 401 -> new Checked(Answer.REFUSED, "Nexus did not accept that user name and password.");
            case 403 -> new Checked(Answer.REFUSED,
                    "Nexus accepted the login, but it may not read the knowledge bases. Ask whoever gave it to you.");
            case 429 -> new Checked(Answer.LOCKED, "Nexus has paused this login after too many wrong passwords."
                    + " Wait a few minutes, then try again.");
            default -> new Checked(Answer.NO_ANSWER, "Nexus answered " + status + ". Try again in a little while.");
        };
    }

    /**
     * What is wrong with the login the dashboard reads Nexus with, for the notice that asks the person to sign in.
     *
     * @param login the login, if there is one
     * @param check what Nexus said of it, asked only when there is one
     * @return the problem, or empty when the login works or Nexus could not say
     * @throws InterruptedException if interrupted while asking
     */
    static Optional<Problem> problem(Optional<Credentials> login, CheckFunction check) throws InterruptedException {
        if (login.isEmpty()) {
            return Optional.of(Problem.MISSING);
        }
        return switch (check.check(login.get()).answer()) {
            case REFUSED -> Optional.of(Problem.REFUSED);
            case LOCKED -> Optional.of(Problem.LOCKED);
            case ACCEPTED, NO_ANSWER -> Optional.empty();
        };
    }

    /** A check of a login against Nexus, so the notice's rule can be tried without the network. */
    @FunctionalInterface
    interface CheckFunction {
        /**
         * Asks.
         *
         * @param login the login
         * @return what Nexus said
         * @throws InterruptedException if interrupted while asking
         */
        Checked check(Credentials login) throws InterruptedException;
    }
}
