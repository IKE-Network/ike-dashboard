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

import network.ike.desktop.BuildInfo;
import network.ike.desktop.reports.ReportSettings;

import java.util.List;
import java.util.function.Supplier;

/**
 * Where a problem report from the IKE Dashboard goes, and what it says: the IKE Network's issues on GitHub,
 * about the dashboard itself ({@code from:ike-dashboard}) or about Komet ({@code from:komet}), which the form
 * asks. A report says which dashboard and which Komets are installed, on which system and Java. It never names
 * a knowledge base, a folder or who Komet is opened as.
 */
final class DashboardReports {

    /** The label of a report about the dashboard. */
    static final String LABEL = "from:ike-dashboard";

    /** The issue template of a report about the dashboard. */
    static final String TEMPLATE = "ike-dashboard-report.yml";

    /** The label of a report about Komet, as Komet's own reports have. */
    static final String KOMET_LABEL = "from:komet";

    /** The issue template of a report about Komet. */
    static final String KOMET_TEMPLATE = "komet-report.yml";

    private DashboardReports() {
    }

    /**
     * Where the dashboard's reports go and what they say.
     *
     * @param komets the Komets installed, as the dashboard last read them
     * @return the settings
     */
    static ReportSettings settings(Supplier<List<KometInstallation>> komets) {
        return ReportSettings.of(ReportSettings.IKE_ISSUES, ReportSettings.IKE_REPORTS_APP,
                        new ReportSettings.Subject("IKE Dashboard", LABEL, TEMPLATE,
                                () -> dashboardFacts(BuildInfo.ofApplication(), komets.get())))
                .withSubject(new ReportSettings.Subject("Komet", KOMET_LABEL, KOMET_TEMPLATE,
                        () -> kometFacts(komets.get())))
                .withRecentLog(DashboardLog::recent);
    }

    /**
     * The facts of a report about the dashboard.
     *
     * @param dashboard the dashboard's version
     * @param komets    the Komets installed
     * @return the facts, as lines
     */
    static String dashboardFacts(BuildInfo dashboard, List<KometInstallation> komets) {
        StringBuilder facts = new StringBuilder();
        facts.append(dashboard.version().isBlank() ? "IKE Dashboard, a development version that recorded no version"
                : "IKE Dashboard " + dashboard.version() + (dashboard.builtAt().isBlank() ? "" : ", built " + dashboard.builtAt()));
        facts.append('\n').append(system()).append('\n');
        facts.append("Java ").append(System.getProperty("java.runtime.version", System.getProperty("java.version", "")));
        String javafx = System.getProperty("javafx.runtime.version", "");
        if (!javafx.isBlank()) {
            facts.append(", JavaFX ").append(javafx);
        }
        facts.append('\n').append(installed(komets));
        return facts.toString();
    }

    /**
     * The facts of a report about Komet, sent from the dashboard: the Komets installed and the system. Which
     * Komet the problem was in, the person says in the report.
     *
     * @param komets the Komets installed
     * @return the facts, as lines
     */
    static String kometFacts(List<KometInstallation> komets) {
        return installed(komets) + "\n" + system();
    }

    private static String installed(List<KometInstallation> komets) {
        return komets.isEmpty() ? "No Komet installed"
                : "Komet installed: " + String.join("; ", komets.stream().map(KometInstallation::label).toList());
    }

    private static String system() {
        return System.getProperty("os.name", "") + " " + System.getProperty("os.version", "") + " on "
                + System.getProperty("os.arch", "");
    }
}
