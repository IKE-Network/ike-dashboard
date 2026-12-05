package network.ike.dashboard.app;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Where a running Komet writes its logs (KEC, 2026-12-04: "You should be able to identify where komet is
 * writing its logs?"; IKE-Network/ike-issues#1438): read from the configuration that Komet's command line
 * names, with no default assumed.
 */
class KometLogsTest {

    @TempDir
    Path dir;

    /**
     * A log configuration as a Komet image has it in {@code conf/log4j2.xml}: the folder is a property made
     * from the person's home folder, and three files are written in it, each named by the time.
     *
     * @param folder the value of the property that names the folder
     * @return the configuration's text
     */
    static String configuration(String folder) {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <Configuration status="WARN">
                    <Properties>
                        <Property name="LOG_PATTERN">%%d{HH:mm:ss,SSS} [%%-5p] %%c{1.} - %%m%%n</Property>
                        <Property name="LOG_BASE_PATH">%s</Property>
                        <Property name="FILE_SIZE_LIMIT">100MB</Property>
                        <Property name="LOG_RETENTION_DAYS">P30D</Property>
                    </Properties>
                    <Appenders>
                        <Console name="console" target="SYSTEM_OUT">
                            <PatternLayout pattern="${LOG_PATTERN}"/>
                        </Console>
                        <RollingFile name="rollingFile" filePattern="${LOG_BASE_PATH}/%%d{ISO8601_BASIC}.log">
                            <PatternLayout pattern="${LOG_PATTERN}"/>
                        </RollingFile>
                        <RollingFile name="rulesFile" filePattern="${LOG_BASE_PATH}/%%d{ISO8601_BASIC}-rules.log">
                            <PatternLayout pattern="${LOG_PATTERN}"/>
                        </RollingFile>
                    </Appenders>
                    <Loggers>
                        <Root level="INFO">
                            <AppenderRef ref="console"/>
                            <AppenderRef ref="rollingFile"/>
                        </Root>
                    </Loggers>
                </Configuration>
                """.formatted(folder);
    }

    private Path write(String name, String text) throws IOException {
        Path file = dir.resolve(name);
        Files.createDirectories(file.getParent());
        return Files.writeString(file, text);
    }

    @Test
    void theFolderIsReadFromTheConfigurationThatKometsCommandLineNames() throws IOException {
        Path configuration = write("image/conf/log4j2.xml", configuration("${sys:user.home}/Solor/komet/logs"));
        Path home = dir.resolve("home");

        Optional<Path> folder = KometLogs.folder(Optional.of(dir.resolve("elsewhere/bin/java")),
                List.of("--enable-preview", KometLogs.CONFIGURATION_OPTION + configuration, "-Xmx8g", "--kb=" + dir.resolve("pizza")), home);

        assertThat(folder).contains(home.resolve("Solor").resolve("komet").resolve("logs"));
    }

    @Test
    void theHomeFolderIsTheOneOnKometsCommandLineWhenItNamesOne() throws IOException {
        Path configuration = write("image/conf/log4j2.xml", configuration("${sys:user.home}/Solor/komet/logs"));
        Path other = dir.resolve("another-home");

        Optional<Path> folder = KometLogs.folder(Optional.empty(),
                List.of("-Duser.home=" + other, KometLogs.CONFIGURATION_OPTION + configuration.toUri()), dir.resolve("home"));

        assertThat(folder).as("the configuration may be named as a file: address").contains(other.resolve("Solor").resolve("komet").resolve("logs"));
    }

    @Test
    void whatIsKnownOfKometsOwnPropertiesIsUsedAndItsCommandLineComesFirst() throws IOException {
        Path configuration = write("image/conf/log4j2.xml", configuration("${sys:user.home}/Solor/${sys:komet.logs}"));
        Path komets = dir.resolve("home-as-komet-has-it");

        Optional<Path> folder = KometLogs.folder(Optional.empty(),
                List.of(KometLogs.CONFIGURATION_OPTION + configuration, "-Dkomet.logs=logs-from-the-command-line"),
                name -> switch (name) {
                    case "user.home" -> Optional.of(komets.toString());
                    case "komet.logs" -> Optional.of("logs-the-dashboard-was-told");
                    default -> Optional.empty();
                });

        assertThat(folder).contains(komets.resolve("Solor").resolve("logs-from-the-command-line"));
    }

    @Test
    void aKometWhoseCommandLineNamesNoConfigurationReadsTheOneBesideItsRuntime() throws IOException {
        Path logs = dir.resolve("logs-of-this-komet");
        write("image/conf/log4j2.xml", configuration(logs.toString().replace('\\', '/')));
        Path java = write("image/bin/java", "the runtime's java");

        assertThat(KometLogs.folder(Optional.of(java), List.of("-Xmx8g"), dir.resolve("home"))).contains(logs);
        assertThat(KometLogs.folder(Optional.of(dir.resolve("no-image/bin/java")), List.of("-Xmx8g"), dir.resolve("home")))
                .as("a Komet with no configuration the dashboard can find").isEmpty();
    }

    @Test
    void aFolderTheDashboardCannotSeeIsNotGuessed() throws IOException {
        Path home = dir.resolve("home");
        Path fromTheEnvironment = write("a/log4j2.xml", configuration("${env:KOMET_LOGS}/logs"));
        Path relative = write("b/log4j2.xml", configuration("logs"));
        Path dated = write("c/log4j2.xml", configuration("${sys:user.home}/logs/%d{yyyy-MM}"));
        Path noFile = write("d/log4j2.xml", "<Configuration><Appenders><Console name=\"console\"/></Appenders></Configuration>");
        Path broken = write("e/log4j2.xml", "<Configuration><Appenders>");

        for (Path configuration : List.of(fromTheEnvironment, relative, dated, noFile, broken)) {
            assertThat(KometLogs.folder(Optional.empty(), List.of(KometLogs.CONFIGURATION_OPTION + configuration), home))
                    .as(configuration.getParent().getFileName().toString()).isEmpty();
        }
        assertThat(KometLogs.folder(Optional.empty(), List.of(KometLogs.CONFIGURATION_OPTION + dir.resolve("missing.xml")), home))
                .isEmpty();
    }

    @Test
    void aConfigurationThatNamesItsFileOutrightGivesThatFilesFolder() throws IOException {
        Path logs = dir.resolve("plain").resolve("logs");
        Path configuration = write("f/log4j2.xml", """
                <Configuration>
                    <Appenders>
                        <File name="file" fileName="%s/komet.log"/>
                    </Appenders>
                </Configuration>
                """.formatted(logs.toString().replace('\\', '/')));

        assertThat(KometLogs.folder(configuration, name -> Optional.empty())).contains(logs);
    }
}
