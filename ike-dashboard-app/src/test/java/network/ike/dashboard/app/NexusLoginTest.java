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

import com.sun.net.httpserver.HttpServer;
import network.ike.dashboard.download.Credentials;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.prefs.Preferences;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The Nexus login given in the dashboard's window (IKE-Network/ike-issues#1484): where it is kept, that it is
 * used before {@code settings.xml}, what Nexus's answers say of it, and the notice that asks the person to sign in.
 * A {@link HttpServer} stands in for Nexus.
 */
class NexusLoginTest {

    private final Preferences root = Preferences.userRoot().node("network/ike/dashboard-test/login-" + UUID.randomUUID());
    private final DashboardPreferences preferences = new DashboardPreferences(root);

    @AfterEach
    void removeNode() throws Exception {
        root.removeNode();
    }

    @Test
    void aLoginIsKeptInItsServersNodeAndForgotten() throws Exception {
        assertThat(NexusLogin.saved(preferences, "ike-restricted")).isEmpty();

        NexusLogin.save(preferences, "ike-restricted", new Credentials(" jblaya ", " a&b<c ".toCharArray()));

        Preferences node = root.node("nexus-logins").node("ike-restricted");
        assertThat(node.get("username", null)).as("the user name, without spaces around it").isEqualTo("jblaya");
        assertThat(node.get("password", null)).as("the password exactly as typed").isEqualTo(" a&b<c ");
        assertThat(NexusLogin.saved(preferences, "ike-restricted")).hasValueSatisfying(login -> {
            assertThat(login.username()).isEqualTo("jblaya");
            assertThat(new String(login.password())).isEqualTo(" a&b<c ");
        });
        assertThat(NexusLogin.saved(preferences, "ike-public")).as("each server its own").isEmpty();

        NexusLogin.forget(preferences, "ike-restricted");
        assertThat(NexusLogin.saved(preferences, "ike-restricted")).isEmpty();
        assertThat(root.node("nexus-logins").nodeExists("ike-restricted")).isFalse();
    }

    @Test
    void aLoginMissingItsUserNameOrPasswordIsNone() throws Exception {
        Preferences node = root.node("nexus-logins").node("ike-restricted");
        node.put("username", "jblaya");
        assertThat(NexusLogin.saved(preferences, "ike-restricted")).isEmpty();
        node.remove("username");
        node.put("password", "secret");
        assertThat(NexusLogin.saved(preferences, "ike-restricted")).isEmpty();
    }

    @Test
    void theLoginGivenInTheWindowIsUsedBeforeSettingsXml() throws Exception {
        Path folder = Files.createTempDirectory("settings");
        Path settings = folder.resolve("settings.xml");
        Files.writeString(settings, """
                <settings><servers><server>
                  <id>ike-restricted</id><username>maven-user</username><password>maven-password</password>
                </server></servers></settings>
                """);
        RepositoryAccess fromSettings = RepositoryAccess.fromSettings(RepositoryAccess.RESTRICTED_URL,
                RepositoryAccess.RESTRICTED_SERVER_ID, settings, Map.of());

        assertThat(NexusLogin.preferSaved(Optional.empty(), fromSettings)).as("none kept: settings.xml, as before")
                .isEqualTo(fromSettings);
        RepositoryAccess preferred = NexusLogin.preferSaved(
                Optional.of(new Credentials("jblaya", "typed".toCharArray())), fromSettings);
        assertThat(preferred.url()).isEqualTo(RepositoryAccess.RESTRICTED_URL);
        assertThat(preferred.serverId()).isEqualTo(RepositoryAccess.RESTRICTED_SERVER_ID);
        assertThat(preferred.credentials()).hasValueSatisfying(login -> assertThat(login.username()).isEqualTo("jblaya"));

        RepositoryAccess none = RepositoryAccess.fromSettings(RepositoryAccess.RESTRICTED_URL,
                RepositoryAccess.RESTRICTED_SERVER_ID, folder.resolve("absent.xml"), Map.of());
        assertThat(NexusLogin.preferSaved(Optional.of(new Credentials("jblaya", "typed".toCharArray())), none)
                .credentials()).as("a clean machine, with no settings.xml").isPresent();
    }

    @Test
    void nexusAnswersSayWhatIsWrongWithTheLogin() {
        assertThat(NexusLogin.answer(200).answer()).isEqualTo(NexusLogin.Answer.ACCEPTED);
        assertThat(NexusLogin.answer(401).answer()).isEqualTo(NexusLogin.Answer.REFUSED);
        assertThat(NexusLogin.answer(403).answer()).isEqualTo(NexusLogin.Answer.REFUSED);
        assertThat(NexusLogin.answer(403).detail()).contains("may not read");
        assertThat(NexusLogin.answer(429).answer()).isEqualTo(NexusLogin.Answer.LOCKED);
        assertThat(NexusLogin.answer(429).detail()).contains("Wait a few minutes");
        assertThat(NexusLogin.answer(500).answer()).isEqualTo(NexusLogin.Answer.NO_ANSWER);
        assertThat(NexusLogin.answer(502).detail()).contains("502");
    }

    @Test
    void theNoticeAsksWhenThereIsNoLoginOrNexusRefusesIt() throws Exception {
        Credentials login = new Credentials("jblaya", "pw".toCharArray());
        List<Credentials> asked = new ArrayList<>();
        assertThat(NexusLogin.problem(Optional.empty(), checked -> {
            asked.add(checked);
            return NexusLogin.answer(200);
        })).contains(NexusLogin.Problem.MISSING);
        assertThat(asked).as("with no login, Nexus is not asked").isEmpty();
        assertThat(NexusLogin.problem(Optional.of(login), checked -> NexusLogin.answer(401))).contains(NexusLogin.Problem.REFUSED);
        assertThat(NexusLogin.problem(Optional.of(login), checked -> NexusLogin.answer(429))).contains(NexusLogin.Problem.LOCKED);
        assertThat(NexusLogin.problem(Optional.of(login), checked -> NexusLogin.answer(200))).isEmpty();
        assertThat(NexusLogin.problem(Optional.of(login), checked -> NexusLogin.answer(503)))
                .as("offline or a Nexus error raises no notice").isEmpty();
    }

    @Test
    void theCheckAsksTheRepositorysSearchWithTheLogin() throws Exception {
        HttpServer nexus = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicReference<String> query = new AtomicReference<>();
        String good = "Basic " + Base64.getEncoder().encodeToString("jblaya:right".getBytes(StandardCharsets.UTF_8));
        nexus.createContext("/service/rest/v1/search/assets", exchange -> {
            query.set(exchange.getRequestURI().getQuery());
            String authorization = exchange.getRequestHeaders().getFirst("Authorization");
            int status = authorization == null ? 403 : authorization.equals(good) ? 200 : 401;
            byte[] body = "{\"items\":[]}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        nexus.start();
        try {
            String url = "http://127.0.0.1:" + nexus.getAddress().getPort() + "/repository/ike-restricted/";
            HttpClient http = HttpClient.newHttpClient();
            assertThat(NexusLogin.check(http, url, new Credentials("jblaya", "right".toCharArray())).answer())
                    .isEqualTo(NexusLogin.Answer.ACCEPTED);
            assertThat(query.get()).contains("repository=ike-restricted");
            assertThat(NexusLogin.check(http, url, new Credentials("jblaya", "wrong".toCharArray())).answer())
                    .isEqualTo(NexusLogin.Answer.REFUSED);
        } finally {
            nexus.stop(0);
        }
        assertThat(NexusLogin.check(HttpClient.newHttpClient(),
                "http://127.0.0.1:" + nexus.getAddress().getPort() + "/repository/ike-restricted/",
                new Credentials("jblaya", "right".toCharArray())).answer())
                .as("Nexus gone").isEqualTo(NexusLogin.Answer.NO_ANSWER);
    }

    @Test
    void theSignInNoticeComesFirstAndSaysWhatIsWrong() {
        Instant now = Instant.parse("2026-12-16T12:00:00Z");
        List<Notice> notices = Notices.compute(new Notices.Inputs(List.of(), List.of(), Map.of(), Optional.empty(), List.of(),
                Optional.empty(), Optional.empty(), Map.of(), Set.of(), Set.of(), Optional.empty(), List.of(), now,
                Optional.of(NexusLogin.Problem.MISSING)), id -> false);
        assertThat(notices).singleElement().satisfies(notice -> {
            assertThat(notice.id()).isEqualTo(Notices.SIGN_IN);
            assertThat(notice.title()).isEqualTo("Sign in to Nexus");
            assertThat(notice.action()).contains(new NoticeAction.SignIn());
            assertThat(notice.action().orElseThrow().label()).isEqualTo("Sign in…");
        });
        assertThat(Notices.signIn(NexusLogin.Problem.REFUSED).title()).isEqualTo("Nexus did not accept your login");
        assertThat(Notices.signIn(NexusLogin.Problem.LOCKED).title()).isEqualTo("Nexus has paused your login");
        assertThat(Notices.compute(new Notices.Inputs(List.of(), List.of(), Map.of(), Optional.empty(), List.of(),
                Optional.empty(), Optional.empty(), Map.of(), Set.of(), Set.of(), Optional.empty(), List.of(), now),
                id -> false)).as("nothing wrong: no notice").isEmpty();
        assertThat(Notices.compute(new Notices.Inputs(List.of(), List.of(), Map.of(), Optional.empty(), List.of(),
                Optional.empty(), Optional.empty(), Map.of(), Set.of(), Set.of(), Optional.empty(), List.of(), now,
                Optional.of(NexusLogin.Problem.MISSING)), Notices.SIGN_IN::equals)).as("dismissed").isEmpty();
    }
}
