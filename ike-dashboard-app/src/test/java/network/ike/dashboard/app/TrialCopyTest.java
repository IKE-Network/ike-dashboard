package network.ike.dashboard.app;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A trial copy records its purpose (KEC, 2026-12-03, addition 4 of decision 25 of {@code dev-ike-dashboard};
 * IKE-Network/ike-issues#1428): a small file in the folder says what the copy is for, the date, who made it and
 * the folder it came from, and nothing but that file makes a folder a trial copy.
 */
class TrialCopyTest {

    private static final Instant MADE = Instant.parse("2026-12-04T22:30:00Z");
    private static final ZoneId UTC = ZoneId.of("UTC");
    private static final Authors.Reading AUTHORS = new Authors.Found(Path.of("authors.properties"),
            new Authors(new Authors.Author("Test Person", "person@example.org"),
                    Optional.of(new Authors.Author("Test Assistant", "assistant@example.org")), List.of()));
    private static final Authors.Reading NO_ASSISTANT = new Authors.Found(Path.of("authors.properties"),
            new Authors(new Authors.Author("Test Person", "person@example.org"), Optional.empty(), List.of()));

    @TempDir
    Path solor;

    @Test
    void theSmallFileIsReadBackAsItWasWritten() throws IOException {
        Path folder = Files.createDirectories(solor.resolve("pizza-trial"));
        // Characters that a file of this kind reads as its own, and letters outside ASCII, come back as given.
        TrialCopy.Note note = TrialCopy.made("check #1427: C:\\temp = où? ünïcode", MADE, "Test Assistant", "pizza-kb");

        TrialCopy.write(folder, note);

        assertThat(TrialCopy.read(folder)).contains(note);
        assertThat(Files.readAllLines(folder.resolve(TrialCopy.FILE)).stream().filter(line -> !line.startsWith("#")))
                .containsExactly("purpose=check #1427: C:\\\\temp = où? ünïcode", "made=2026-12-04T22:30:00Z",
                        "maker=Test Assistant", "source=pizza-kb");
        assertThat(note.text(UTC)).isEqualTo("Trial copy for: check #1427: C:\\temp = où? ünïcode."
                + " Made 2026-12-04 by Test Assistant, from pizza-kb.");
        assertThat(note.dateText(UTC)).isEqualTo("made 2026-12-04");
    }

    @Test
    void aFolderThatWasMadeBeforeIsMarkedWithTheDateItWasMarked() throws IOException {
        Path folder = Files.createDirectories(solor.resolve("pizza-old"));
        TrialCopy.Note note = TrialCopy.marked("a trial of the upgrade", MADE, "Test Person");

        TrialCopy.write(folder, note);

        assertThat(TrialCopy.read(folder)).contains(note);
        assertThat(Files.readString(folder.resolve(TrialCopy.FILE))).contains("marked=2026-12-04T22:30:00Z").doesNotContain("made=")
                .doesNotContain("source=");
        assertThat(note.text(UTC)).isEqualTo("Trial copy for: a trial of the upgrade. Marked as a trial copy 2026-12-04 by Test Person.");
        assertThat(note.dateText(UTC)).isEqualTo("marked 2026-12-04");
    }

    @Test
    void onlyTheFileMakesAFolderATrialCopy() throws IOException {
        Path named = Files.createDirectories(solor.resolve("pizza-trial-of-something"));
        Path empty = Files.createDirectories(solor.resolve("pizza-empty-file"));
        Files.writeString(empty.resolve(TrialCopy.FILE), "");
        Path noDate = Files.createDirectories(solor.resolve("pizza-no-date"));
        Files.writeString(noDate.resolve(TrialCopy.FILE), "purpose=a trial\nmade=last week\n");
        Path removed = Files.createDirectories(solor.resolve("pizza-removed"));
        TrialCopy.write(removed, TrialCopy.made("a trial", MADE, "Test Person", "pizza-kb"));
        TrialCopy.remove(removed);
        TrialCopy.remove(removed);                       // removing what is not there is no failure

        assertThat(TrialCopy.read(named)).as("a name says nothing").isEmpty();
        assertThat(TrialCopy.read(empty)).isEmpty();
        assertThat(TrialCopy.read(noDate)).isEmpty();
        assertThat(TrialCopy.read(removed)).isEmpty();
        assertThat(TrialCopy.read(solor.resolve("no-such-folder"))).isEmpty();
    }

    @Test
    void whatACopyIsForIsAFewWordsAndAnEmptyAnswerIsNoTrialCopy() {
        assertThat(TrialCopy.purpose("  a trial\n of   the upgrade ")).contains("a trial of the upgrade");
        assertThat(TrialCopy.purpose("   ")).isEmpty();
        assertThat(TrialCopy.purpose(null)).isEmpty();
        assertThat(TrialCopy.purposeProblem("")).isEmpty();
        assertThat(TrialCopy.purposeProblem("x".repeat(80))).isEmpty();
        assertThat(TrialCopy.purposeProblem("x".repeat(81)))
                .contains("What it is for takes a few words, 80 characters at most. These are 81.");
    }

    @Test
    void theMakerIsThePersonOrTheAssistantOfTheFileOfAuthors() {
        Authors.Reading absent = new Authors.Absent(Path.of("authors.properties"));

        assertThat(TrialCopy.maker(AUTHORS, false, "kec")).isEqualTo("Test Person");
        assertThat(TrialCopy.maker(AUTHORS, true, "kec")).isEqualTo("Test Assistant");
        assertThat(TrialCopy.maker(absent, false, "kec")).as("with no file, the name the system has").isEqualTo("kec");
        assertThatThrownBy(() -> TrialCopy.maker(NO_ASSISTANT, true, "kec")).isInstanceOf(IllegalStateException.class)
                .hasMessage("by=assistant needs an assistant in the file of authors, authors.properties. It names none.");
        assertThatThrownBy(() -> TrialCopy.maker(absent, true, "kec")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aTrialCopyIsOldFromTwoWeeksOnAndTheOldestIsListedFirst() throws IOException {
        KnowledgeBase recent = folder("pizza-recent", TrialCopy.made("recent", MADE.minus(Duration.ofDays(13)), "Test Person", "pizza-kb"));
        KnowledgeBase old = folder("pizza-old", TrialCopy.made("old", MADE.minus(Duration.ofDays(14)), "Test Person", "pizza-kb"));
        KnowledgeBase older = folder("pizza-older", TrialCopy.marked("older", MADE.minus(Duration.ofDays(40)), "Test Person"));
        KnowledgeBase ordinary = new KnowledgeBase("pizza-kb", Files.createDirectories(solor.resolve("pizza-kb")), StoreKind.ROCKS, 10,
                Optional.empty(), Map.of(), MADE);
        KnowledgeBase gone = new KnowledgeBase("pizza-gone", solor.resolve("pizza-gone"), StoreKind.ROCKS, 10, Optional.empty(),
                Map.of(), MADE);

        List<TrialCopy.Found> found = TrialCopy.find(List.of(recent, ordinary, old, gone, older));

        assertThat(found).extracting(copy -> copy.folder().name()).containsExactly("pizza-older", "pizza-old", "pizza-recent");
        assertThat(TrialCopy.old(found, MADE)).extracting(copy -> copy.folder().name()).containsExactly("pizza-older", "pizza-old");
        assertThat(TrialCopy.OLD).isEqualTo(Duration.ofDays(14));
        assertThat(TrialCopy.OLD_WORDS).isEqualTo("two weeks");
    }

    private KnowledgeBase folder(String name, TrialCopy.Note note) throws IOException {
        Path folder = Files.createDirectories(solor.resolve(name));
        TrialCopy.write(folder, note);
        return new KnowledgeBase(name, folder, StoreKind.ROCKS, 10, Optional.empty(), Map.of(), MADE);
    }
}
