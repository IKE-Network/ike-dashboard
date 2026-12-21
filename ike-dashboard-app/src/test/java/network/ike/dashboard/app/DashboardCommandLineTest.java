package network.ike.dashboard.app;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The dashboard's second program (KEC, 2026-12-03, decision 25 of {@code dev-ike-dashboard};
 * IKE-Network/ike-issues#1422): a command that is refused ends with status 1 and its reason alone.
 */
class DashboardCommandLineTest {

    @Test
    void aCommandThatIsNotUnderstoodEndsWithStatusOneAndOneLineThatListsTheCommands() {
        ByteArrayOutputStream written = new ByteArrayOutputStream();

        int status = DashboardCommandLine.run(new String[] {"no-such-command"}, new PrintStream(written, true, StandardCharsets.UTF_8));

        assertThat(status).isEqualTo(DashboardCommandLine.REFUSED);
        String reason = written.toString(StandardCharsets.UTF_8).strip();
        assertThat(reason).as("the reason, with no stack trace").doesNotContain("\tat ").hasLineCount(1)
                .startsWith("Unknown command no-such-command; use list, ")
                .endsWith("copy, open, trash, reset, komet-trash, komet-install-folder, running, quit");
    }

    @Test
    void aCommandWrittenWrongEndsWithStatusOneAndHowItIsWritten() {
        ByteArrayOutputStream written = new ByteArrayOutputStream();

        int status = DashboardCommandLine.run(new String[] {"copy"}, new PrintStream(written, true, StandardCharsets.UTF_8));

        assertThat(status).isEqualTo(DashboardCommandLine.REFUSED);
        assertThat(written.toString(StandardCharsets.UTF_8).strip()).isEqualTo("copy <folder> <new-name> [for=<a few words>] [by=person|assistant]");
    }
}
