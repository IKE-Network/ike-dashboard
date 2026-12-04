package network.ike.dashboard.app;

import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The port of Komet's UI driver (KEC, 2026-12-03, addition 5 of decision 25 of {@code dev-ike-dashboard};
 * IKE-Network/ike-issues#1429): the operating system gives a free port, and the dashboard says a driver is
 * there only when something answers on it. Each test listens on a real port of this computer.
 */
class DriverPortTest {

    @Test
    void theSystemGivesAPortThatIsFreeAndKometIsGivenItAsAnOption() throws Exception {
        int port = DriverPort.free();

        assertThat(port).isBetween(1024, 65535);
        assertThat(DriverPort.answers(port)).as("nothing listens on it yet").isFalse();
        try (ServerSocket taken = new ServerSocket(port, 1, InetAddress.getLoopbackAddress())) {
            assertThat(taken.getLocalPort()).as("it is free to take").isEqualTo(port);
        }
        assertThat(DriverPort.option(47790)).isEqualTo("-Ddriver.port=47790");
    }

    @Test
    void aPortAnswersOnlyWhileAProgramListensOnIt() throws Exception {
        int port;
        try (ServerSocket listening = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            port = listening.getLocalPort();
            assertThat(DriverPort.answers(port)).isTrue();
        }
        assertThat(DriverPort.answers(port)).isFalse();
    }

    @Test
    void theWaitEndsWhenADriverAnswersOrKometEndsOrThePatienceIsOver() throws Exception {
        int port = DriverPort.free();
        AtomicReference<ServerSocket> late = new AtomicReference<>();
        // A driver that starts to listen a moment after the launch, as Komet's does.
        Thread starting = Thread.ofPlatform().start(() -> {
            try {
                Thread.sleep(600);
                late.set(new ServerSocket(port, 1, InetAddress.getLoopbackAddress()));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        try {
            assertThat(DriverPort.await(port, Duration.ofSeconds(20), () -> true)).isEqualTo(DriverPort.Answer.ANSWERS);
        } finally {
            starting.join();
            if (late.get() != null) {
                late.get().close();
            }
        }

        int silent = DriverPort.free();
        assertThat(DriverPort.await(silent, Duration.ofMillis(600), () -> true)).isEqualTo(DriverPort.Answer.SILENT);
        assertThat(DriverPort.await(silent, Duration.ofSeconds(20), () -> false)).as("a Komet that ended is not waited for")
                .isEqualTo(DriverPort.Answer.KOMET_ENDED);
    }

    @Test
    void theDashboardSaysWhatAnswersAndNotWhatWasGiven() {
        assertThat(DriverPort.said(DriverPort.Answer.ANSWERS, 47790, Duration.ofSeconds(30), "26.1203.1802"))
                .isEqualTo("A UI driver answers on port 47790.");
        assertThat(DriverPort.said(DriverPort.Answer.SILENT, 47790, Duration.ofSeconds(30), "26.1203.1802"))
                .isEqualTo("No UI driver answers on port 47790 after 30 seconds. Komet 26.1203.1802 may have no UI driver."
                        + " A Komet that has none ignores the port.");
        assertThat(DriverPort.said(DriverPort.Answer.KOMET_ENDED, 47790, Duration.ofSeconds(30), "26.1203.1802"))
                .isEqualTo("Komet ended before a UI driver answered on port 47790. Its log says why.");
        assertThat(DriverPort.shown(47790, true)).isEqualTo("47790");
        assertThat(DriverPort.shown(47790, false)).isEqualTo("47790, no answer");
    }
}
