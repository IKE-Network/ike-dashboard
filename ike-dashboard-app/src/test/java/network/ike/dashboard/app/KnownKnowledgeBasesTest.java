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

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.prefs.Preferences;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A knowledge base is new to the person when it appears on Nexus after the dashboard first looked, and
 * until a copy of it is here; how lately it was deployed says nothing. Kept in a real preferences node.
 */
class KnownKnowledgeBasesTest {

    private static final Instant NOW = Instant.parse("2026-11-30T12:00:00Z");
    private static final Coordinate PIZZA = new Coordinate("network.ike.data", "pizza-kb", "20250627.1-SNAPSHOT");
    private static final Coordinate RXNORM = new Coordinate("network.ike.data", "rxnorm-kb", "1-SNAPSHOT");
    private static final Coordinate HEART = new Coordinate("org.example.kb", "heart-kb", "1-SNAPSHOT");

    private final Preferences node = Preferences.userRoot().node("network/ike/dashboard-test/known-" + UUID.randomUUID());
    private final KnownKnowledgeBases known = new KnownKnowledgeBases(node);

    @AfterEach
    void removeTestNode() throws Exception {
        node.removeNode();
    }

    @Test
    void whatTheFirstCatalogListsWasThereBeforeSoNoneOfItIsNew() {
        assertThat(known.record(List.of(PIZZA, RXNORM), knowledgeBase -> false, NOW)).isEmpty();
        assertThat(known.record(List.of(PIZZA, RXNORM), knowledgeBase -> false, NOW.plusSeconds(3600)))
                .as("nor on any later look").isEmpty();
    }

    @Test
    void oneThatAppearsLaterIsNewUntilACopyIsHereAndNotAgainAfterTheCopyIsGone() {
        known.record(List.of(PIZZA), knowledgeBase -> false, NOW);

        assertThat(known.record(List.of(PIZZA, HEART), knowledgeBase -> false, NOW.plusSeconds(60)))
                .containsExactly("org.example.kb:heart-kb");
        assertThat(known.record(List.of(PIZZA, new Coordinate("org.example.kb", "heart-kb", "2-SNAPSHOT")),
                knowledgeBase -> false, NOW.plusSeconds(120))).as("still new, at whatever version it is deployed again")
                .containsExactly("org.example.kb:heart-kb");
        assertThat(known.record(List.of(PIZZA, HEART), HEART::equals, NOW.plusSeconds(180))).as("downloaded").isEmpty();
        assertThat(known.record(List.of(PIZZA, HEART), knowledgeBase -> false, NOW.plusSeconds(240)))
                .as("moved to the Trash: it is known, not new again").isEmpty();
    }

    @Test
    void oneAlreadyHereWhenItIsFirstSeenIsNotNew() {
        known.record(List.of(PIZZA), knowledgeBase -> false, NOW);

        assertThat(known.record(List.of(PIZZA, HEART), HEART::equals, NOW.plusSeconds(60))).isEmpty();
        assertThat(known.record(List.of(PIZZA, HEART), knowledgeBase -> false, NOW.plusSeconds(120))).isEmpty();
    }

    @Test
    void aCatalogThatListsNothingIsNotTheFirst() {
        assertThat(known.record(List.of(), knowledgeBase -> false, NOW)).isEmpty();

        assertThat(known.record(List.of(PIZZA, RXNORM), knowledgeBase -> false, NOW.plusSeconds(60)))
                .as("or everything would be new the first time Nexus answers").isEmpty();
    }

    @Test
    void aReportReadsWhatIsNewAndRecordsNothing() {
        assertThat(known.fresh(List.of(PIZZA), knowledgeBase -> false)).as("no catalog recorded yet").isEmpty();
        known.record(List.of(PIZZA), knowledgeBase -> false, NOW);

        Set<String> read = known.fresh(List.of(PIZZA, HEART, RXNORM), RXNORM::equals);

        assertThat(read).as("not seen before and not here").containsExactly("org.example.kb:heart-kb");
        assertThat(known.record(List.of(PIZZA, HEART), knowledgeBase -> false, NOW.plusSeconds(60)))
                .as("the window still finds it new, since the report recorded nothing").containsExactly("org.example.kb:heart-kb");
    }

    @Test
    void aLongNameIsKeptUnderAKeyPreferencesAccept() {
        Coordinate longName = new Coordinate("org.example.a.very.long.group.identifier.for.knowledge.bases",
                "an-artifact-identifier-that-is-also-quite-long-kb", "1-SNAPSHOT");
        assertThat(KnownKnowledgeBases.key(longName).length()).isGreaterThan(Preferences.MAX_KEY_LENGTH);
        known.record(List.of(PIZZA), knowledgeBase -> false, NOW);

        assertThat(known.record(List.of(PIZZA, longName), knowledgeBase -> false, NOW.plusSeconds(60)))
                .containsExactly(KnownKnowledgeBases.key(longName));
    }
}
