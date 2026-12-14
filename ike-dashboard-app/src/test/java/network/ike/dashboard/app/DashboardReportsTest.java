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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** What a problem report from the IKE Dashboard says, and where it goes. */
class DashboardReportsTest {

    private static final List<KometInstallation> KOMETS = List.of(
            new KometInstallation("Komet", "26.1213.1500", Path.of("/Applications/Komet.app"), Path.of("x")),
            new KometInstallation("Komet", "26.1213.1720", Path.of("/Users/jdoe/komet"), Path.of("y"), true));

    @TempDir
    Path folder;

    @AfterEach
    void stop() {
        DashboardLog.stop();
        DashboardLog.forgetRecent();
    }

    @Test
    void aReportIsAboutTheDashboardOrAboutKometEachWithItsLabelAndTemplate() {
        ReportSettings settings = DashboardReports.settings(() -> KOMETS);
        assertThat(settings.repository()).isEqualTo(ReportSettings.IKE_ISSUES);
        assertThat(settings.subjects()).extracting(ReportSettings.Subject::name).containsExactly("IKE Dashboard", "Komet");
        assertThat(settings.subjects()).extracting(ReportSettings.Subject::label)
                .containsExactly("from:ike-dashboard", "from:komet");
        assertThat(settings.subjects()).extracting(ReportSettings.Subject::template)
                .containsExactly("ike-dashboard-report.yml", "komet-report.yml");
    }

    @Test
    void theDashboardsFactsNameItTheSystemJavaAndTheKometsInstalledButNoFolder() {
        String facts = DashboardReports.dashboardFacts(new BuildInfo("26.1213.900", "2026-12-13 09:00 UTC"), KOMETS);
        List<String> lines = facts.lines().toList();
        assertThat(lines.get(0)).isEqualTo("IKE Dashboard 26.1213.900, built 2026-12-13 09:00 UTC");
        assertThat(lines.get(1)).startsWith(System.getProperty("os.name"));
        assertThat(lines.get(2)).startsWith("Java ");
        assertThat(lines.get(3)).isEqualTo("Komet installed: Komet 26.1213.1500; Komet 26.1213.1720, built on this computer");
        assertThat(facts).doesNotContain("/Applications").doesNotContain("/Users");
    }

    @Test
    void aReportAboutKometSaysWhichKometsAreInstalled() {
        assertThat(DashboardReports.kometFacts(KOMETS)).startsWith("Komet installed: Komet 26.1213.1500;");
        assertThat(DashboardReports.kometFacts(List.of())).startsWith("No Komet installed\n");
        assertThat(DashboardReports.dashboardFacts(BuildInfo.UNRECORDED, List.of()))
                .startsWith("IKE Dashboard, a development version that recorded no version\n");
    }

    @Test
    void theWarningsAndErrorsTheDashboardLoggedAreOfferedButNotWhatItDid() {
        DashboardLog.start(folder, DashboardLog.WINDOW,
                Clock.fixed(Instant.parse("2026-12-13T17:41:02Z"), ZoneId.of("UTC")));
        DashboardLog.info("Opening pizza-kb in Komet 26.1213.1500");
        DashboardLog.warn("Copy pizza-kb did not start: pizza-kb is open in Komet.");
        DashboardLog.error("Could not read the knowledge bases.", new IOException("no such folder\nsecond line"));
        assertThat(DashboardReports.settings(List::of).recentLog().get()).containsExactly(
                "17:41:02 WARN - Copy pizza-kb did not start: pizza-kb is open in Komet.",
                "17:41:02 ERROR - Could not read the knowledge bases. (java.io.IOException: no such folder)");
    }
}
