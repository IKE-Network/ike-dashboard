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

import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.function.Predicate;
import java.util.prefs.Preferences;

/**
 * The knowledge bases on Nexus this dashboard has seen, by groupId and artifactId, beside its other
 * settings in {@code java.util.prefs}. They never leave the machine. It is how a knowledge base is new
 * to the person and not merely deployed lately: Nexus says when a knowledge base was last deployed, not
 * when it first appeared, and a pipeline deploys the same ones again and again
 * (IKE-Network/ike-issues#1412).
 *
 * <p>What the first catalog lists was there before the dashboard looked, so none of it is new. A
 * knowledge base that appears in a later catalog is new from then until a copy of it is in
 * {@code ~/Solor}; from then on it is known, and moving the copy to the Trash does not make it new again.
 * Dismissing its notice is kept apart, in {@link NoticeDismissals}.
 */
public final class KnownKnowledgeBases {

    /** The key that says the first catalog was recorded; no knowledge base's key lacks a colon. */
    static final String FIRST_CATALOG = "first-catalog";

    private static final String KNOWN = "known";
    private static final String NEW = "new ";

    private final Preferences preferences;

    /**
     * Keeps what was seen in a preferences node.
     *
     * @param preferences the node
     */
    public KnownKnowledgeBases(Preferences preferences) {
        this.preferences = preferences;
    }

    /**
     * What the dashboard of the person using it has seen.
     *
     * @return it
     */
    public static KnownKnowledgeBases current() {
        return new KnownKnowledgeBases(DashboardPreferences.current().node(DashboardPreferences.Node.KNOWN_KNOWLEDGE_BASES));
    }

    /**
     * The name a knowledge base is known by whatever its version: its groupId and artifactId.
     *
     * @param knowledgeBase the knowledge base, at any version
     * @return {@code groupId:artifactId}
     */
    public static String key(Coordinate knowledgeBase) {
        return knowledgeBase.groupId() + ":" + knowledgeBase.artifactId();
    }

    /**
     * Records what a catalog lists and says which of it is new.
     *
     * @param onNexus the knowledge bases the catalog lists, at any versions
     * @param here    whether a copy of a knowledge base is in {@code ~/Solor}
     * @param now     the time, kept as when a new one was first seen
     * @return the {@link #key keys} of the new ones: first seen after the first catalog, and no copy here since
     */
    public Set<String> record(Collection<Coordinate> onNexus, Predicate<Coordinate> here, Instant now) {
        boolean first = preferences.get(FIRST_CATALOG, null) == null;
        Set<String> fresh = new LinkedHashSet<>();
        for (Coordinate knowledgeBase : onNexus) {
            String key = key(knowledgeBase);
            String stored = NoticeDismissals.key(key);
            String state = preferences.get(stored, null);
            if (first || here.test(knowledgeBase)) {
                if (!KNOWN.equals(state)) {
                    preferences.put(stored, KNOWN);
                }
            } else if (state == null) {
                preferences.put(stored, NEW + now);
                fresh.add(key);
            } else if (state.startsWith(NEW)) {
                fresh.add(key);
            }
        }
        // A catalog that lists nothing is not the first: the next one would make everything new.
        if (first && !onNexus.isEmpty()) {
            preferences.put(FIRST_CATALOG, now.toString());
        }
        return fresh;
    }

    /**
     * Which of what a catalog lists is new, recording nothing: for a report that must change nothing.
     * A knowledge base not seen before counts as new unless no catalog was recorded yet.
     *
     * @param onNexus the knowledge bases the catalog lists, at any versions
     * @param here    whether a copy of a knowledge base is in {@code ~/Solor}
     * @return the {@link #key keys} of the new ones
     */
    public Set<String> fresh(Collection<Coordinate> onNexus, Predicate<Coordinate> here) {
        Set<String> fresh = new LinkedHashSet<>();
        if (preferences.get(FIRST_CATALOG, null) == null) {
            return fresh;
        }
        for (Coordinate knowledgeBase : onNexus) {
            String key = key(knowledgeBase);
            String state = preferences.get(NoticeDismissals.key(key), null);
            if (!here.test(knowledgeBase) && (state == null || state.startsWith(NEW))) {
                fresh.add(key);
            }
        }
        return fresh;
    }
}
