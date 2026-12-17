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

import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.prefs.Preferences;
import java.util.stream.Collectors;

/**
 * The dashboard's settings, kept the way Komet keeps preferences, through {@code java.util.prefs}
 * directly (decision 6 of the {@code dev-ike-dashboard} topic), under the user node
 * {@code network/ike/dashboard}. The Nexus login given in the window is kept beside them, by {@link NexusLogin}.
 *
 * @param solor           the knowledge-base folder
 * @param installLocation where the dashboard installs Komet versions
 * @param repositoryUrl   the Nexus repository knowledge bases are read through
 * @param serverId        the {@code settings.xml} server id of its login
 * @param localRepository the local Maven repository downloads are cached in
 * @param logFolder       where the dashboard and the Komets it starts log
 * @param collections     the collections whose knowledge bases are kept at hand, downloaded or not
 *                        (decision 17): {@value #DEFAULT_COLLECTIONS} unless the person names others
 * @param projects        the folder new knowledge-base projects are made in, each in a folder of its own,
 *                        apart from the knowledge bases themselves
 */
public record DashboardSettings(Path solor, Path installLocation, String repositoryUrl, String serverId,
                                Path localRepository, Path logFolder, Set<String> collections, Path projects) {

    /**
     * The collections tracked when the person has named none: the SOLOR pipeline's, every knowledge base
     * the {@code solor-kb-ws} working set publishes. The preference is a comma-separated list; an empty
     * one tracks none.
     */
    public static final String DEFAULT_COLLECTIONS = "SOLOR";

    /**
     * Copies the collections.
     *
     * @param solor           the knowledge-base folder
     * @param installLocation where the dashboard installs Komet versions
     * @param repositoryUrl   the Nexus repository knowledge bases are read through
     * @param serverId        the {@code settings.xml} server id of its login
     * @param localRepository the local Maven repository downloads are cached in
     * @param logFolder       where the dashboard and the Komets it starts log
     * @param collections     the collections tracked
     * @param projects        the folder new knowledge-base projects are made in
     */
    public DashboardSettings {
        collections = Set.copyOf(collections);
    }

    /**
     * The collections a preference names.
     *
     * @param preference a comma-separated list
     * @return the names, without blanks, in their order
     */
    static Set<String> collections(String preference) {
        return Arrays.stream(preference.split(",")).map(String::strip).filter(name -> !name.isEmpty())
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    /**
     * The settings, from the preferences where set, the defaults otherwise.
     *
     * @param preferences the dashboard's node
     * @param home        the user's home folder
     * @return the settings
     */
    public static DashboardSettings read(Preferences preferences, Path home) {
        return read(preferences, home, OperatingSystem.current(), System.getenv());
    }

    /**
     * The settings, from the preferences where set, the platform's defaults otherwise. On Windows Komet
     * versions install under {@code %LOCALAPPDATA%\Programs\IKE\Komet}, where a per-user installer puts
     * applications, and the logs go to {@code %LOCALAPPDATA%\IKE Dashboard\logs}; elsewhere under
     * {@code ~/Applications/IKE/Komet} and {@code ~/Library/Logs/IKE Dashboard}.
     *
     * @param preferences the dashboard's node
     * @param home        the user's home folder
     * @param platform    the platform
     * @param environment the environment, for {@code LOCALAPPDATA}
     * @return the settings
     */
    static DashboardSettings read(Preferences preferences, Path home, OperatingSystem platform, Map<String, String> environment) {
        Path installLocation;
        Path logFolder;
        if (platform == OperatingSystem.WINDOWS) {
            Path local = OperatingSystem.localAppData(home, environment);
            installLocation = local.resolve("Programs").resolve("IKE").resolve("Komet");
            logFolder = local.resolve("IKE Dashboard").resolve("logs");
        } else {
            installLocation = home.resolve("Applications/IKE/Komet");
            logFolder = home.resolve("Library/Logs/IKE Dashboard");
        }
        return new DashboardSettings(
                Path.of(preferences.get(DashboardPreferences.Key.SOLOR.stored(), home.resolve("Solor").toString())),
                Path.of(preferences.get(DashboardPreferences.Key.INSTALL_LOCATION.stored(), installLocation.toString())),
                preferences.get(DashboardPreferences.Key.REPOSITORY_URL.stored(), RepositoryAccess.RESTRICTED_URL),
                preferences.get(DashboardPreferences.Key.SERVER_ID.stored(), RepositoryAccess.RESTRICTED_SERVER_ID),
                Path.of(preferences.get(DashboardPreferences.Key.LOCAL_REPOSITORY.stored(), home.resolve(".m2/repository").toString())),
                Path.of(preferences.get(DashboardPreferences.Key.LOG_FOLDER.stored(), logFolder.toString())),
                collections(preferences.get(DashboardPreferences.Key.COLLECTIONS.stored(), DEFAULT_COLLECTIONS)),
                Path.of(preferences.get(DashboardPreferences.Key.PROJECTS.stored(), home.resolve("knowledge-bases").toString())));
    }

    /**
     * The settings of the user running the dashboard.
     *
     * @return the settings
     */
    public static DashboardSettings current() {
        return read(DashboardPreferences.current().node(DashboardPreferences.Node.DASHBOARD), Path.of(System.getProperty("user.home")));
    }
}
