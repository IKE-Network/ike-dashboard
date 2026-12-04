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

import java.util.List;
import java.util.Optional;

/**
 * Which installed Komet opens a store: the newest one from a release that can read it. A Komet built on
 * this computer ({@link KometInstallation#builtHere}) is never chosen as the latest (KEC, 2026-12-03,
 * decision 25): a store opens in it only when it is pinned to it, or a command names it.
 *
 * <p>Until Komet's installation manifest says what each version reads (decision 7 of the
 * {@code dev-ike-dashboard} topic), one rule stands in, inferred from when the formats arrived: a 64-bit
 * spined-array store, or any store of entity format 3, needs a Komet from 2026-10-21 or later (version
 * {@code 26.1021} or higher), when the 64-bit provider arrived and began writing format 3. Every other
 * store opens in the newest Komet.
 */
public final class LauncherChoice {

    /** The first Komet version that reads 64-bit spined-array stores and entity format 3. */
    static final String FORMAT_3_SINCE = "26.1021";

    /**
     * The first Komet version that loads a store's unregistered change sets with no window,
     * {@code --load-change-sets} (decision 20 of the {@code dev-ike-dashboard} topic): the first build
     * after the change landed, 2026-11-07 18:31 UTC. An older Komet does not know the option and would
     * open its window instead.
     */
    static final String LOAD_CHANGE_SETS_SINCE = "26.1107.1831";

    private LauncherChoice() {
    }

    /**
     * The Komet that validates an upgrade: the newest that reads the store and knows
     * {@code --load-change-sets}.
     *
     * @param komets        the Komets installed, newest first
     * @param knowledgeBase the store
     * @return the Komet, or empty when none installed can
     */
    public static Optional<KometInstallation> chooseForLoad(List<KometInstallation> komets, KnowledgeBase knowledgeBase) {
        return choose(komets, knowledgeBase).filter(LauncherChoice::loadsChangeSets);
    }

    /**
     * Whether a Komet loads a store's unregistered change sets with no window.
     *
     * @param komet the Komet
     * @return {@code true} from {@value #LOAD_CHANGE_SETS_SINCE} on
     */
    public static boolean loadsChangeSets(KometInstallation komet) {
        return KometInstallations.compareVersions(komet.version(), LOAD_CHANGE_SETS_SINCE) >= 0;
    }

    /**
     * What a store needs of a Komet, for the person: empty when any Komet will do.
     *
     * @param knowledgeBase the store
     * @return the requirement, such as {@code Komet 26.1021 or later}
     */
    public static Optional<String> requirement(KnowledgeBase knowledgeBase) {
        return minimumVersion(knowledgeBase).map(version -> "Komet " + version + " or later");
    }

    /**
     * The Komet a store opens with.
     *
     * @param komets        the Komets installed, newest first
     * @param knowledgeBase the store
     * @return the newest Komet from a release that reads it, or empty when none does
     */
    public static Optional<KometInstallation> choose(List<KometInstallation> komets, KnowledgeBase knowledgeBase) {
        if (!knowledgeBase.kind().opensInKomet()) {
            return Optional.empty();
        }
        return komets.stream().filter(komet -> !komet.builtHere() && reads(komet, knowledgeBase)).findFirst();
    }

    /**
     * The Komet a store opens with when it may be pinned (KEC, 2026-11-08): the pinned version when it is
     * installed and reads the store, a Komet built on this computer included, otherwise the newest Komet
     * from a release that reads it.
     *
     * @param komets        the Komets installed, newest first
     * @param knowledgeBase the store
     * @param pin           the Komet version the store is pinned to, or empty for the latest
     * @return the Komet, or empty when none reads it
     */
    public static Optional<KometInstallation> choose(List<KometInstallation> komets, KnowledgeBase knowledgeBase,
                                                     Optional<String> pin) {
        if (!knowledgeBase.kind().opensInKomet()) {
            return Optional.empty();
        }
        return pin.flatMap(version -> komets.stream().filter(komet -> komet.version().equals(version)
                        && reads(komet, knowledgeBase)).findFirst())
                .or(() -> choose(komets, knowledgeBase));
    }

    /**
     * Whether a Komet reads a store.
     *
     * @param komet         the Komet
     * @param knowledgeBase the store
     * @return {@code true} when the Komet is new enough
     */
    public static boolean reads(KometInstallation komet, KnowledgeBase knowledgeBase) {
        return reads(komet.version(), knowledgeBase);
    }

    /**
     * Whether a Komet version reads a store, installed or not.
     *
     * @param version       the Komet's version
     * @param knowledgeBase the store
     * @return {@code true} when the version is new enough
     */
    public static boolean reads(String version, KnowledgeBase knowledgeBase) {
        return minimumVersion(knowledgeBase)
                .map(minimum -> KometInstallations.compareVersions(version, minimum) >= 0)
                .orElse(true);
    }

    private static Optional<String> minimumVersion(KnowledgeBase knowledgeBase) {
        boolean format3 = knowledgeBase.kind() == StoreKind.SPINED_64
                || knowledgeBase.entityFormat().filter(format -> format >= 3).isPresent();
        return format3 ? Optional.of(FORMAT_3_SINCE) : Optional.empty();
    }
}
