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

/**
 * One installed Komet: a macOS application bundle whose bundle identifier is Komet's, a jlink image
 * the dashboard installed, or a jpackage application image that runs Komet.
 *
 * @param name       the display name, such as {@code Komet Desktop 2026-10-16 346s}
 * @param version    its version, such as {@code 26.1016.346}
 * @param bundle     the {@code .app} or image folder
 * @param executable the launcher inside it, such as {@code Contents/MacOS/<executable>},
 *                   {@code bin/launchKomet} or {@code <name>.exe}
 * @param builtHere  whether it was built on this computer and installed from its folder
 *                   ({@link KometInstaller#installFolder}), and not taken from a release. Such a Komet is
 *                   never the latest: a knowledge base opens in it only when a person chooses it, or a
 *                   command names it (decision 25 of the {@code dev-ike-dashboard} topic)
 */
public record KometInstallation(String name, String version, Path bundle, Path executable, boolean builtHere) {

    /** The bundle identifier every Komet build carries. */
    public static final String BUNDLE_IDENTIFIER = "dev.ikm.komet.desktop";

    /** How a Komet that was built on this computer is marked wherever Komets are listed. */
    public static final String BUILT_HERE_LABEL = "built on this computer";

    /**
     * A Komet that came from a release.
     *
     * @param name       the display name
     * @param version    its version
     * @param bundle     the {@code .app} or image folder
     * @param executable the launcher inside it
     */
    public KometInstallation(String name, String version, Path bundle, Path executable) {
        this(name, version, bundle, executable, false);
    }

    /**
     * This Komet as a list names it: its version, and for one built on this computer, that it was.
     *
     * @return {@code Komet 26.1203.1802}, or {@code Komet 26.1203.1802, built on this computer}
     */
    public String label() {
        return "Komet " + version + (builtHere ? ", " + BUILT_HERE_LABEL : "");
    }
}
