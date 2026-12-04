package network.ike.dashboard.app;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Copy to a new folder (KEC, 2026-11-08): the whole store, its change sets, preferences and repositories included,
 * into a folder beside it, made under a working name the scanner skips and renamed once whole.
 */
class StoreCopyTest {

    @TempDir
    Path solor;

    @Test
    void theWholeStoreIsCopiedAndTheOriginalIsUntouched() throws IOException {
        Path store = solor.resolve("pizza-kb");
        write(store.resolve("rocks/CURRENT"), "data");
        write(store.resolve("changeSets/src/main/resources/mine.zip"), "mine");
        write(store.resolve("changeSets/.git/HEAD"), "ref: refs/heads/main");
        write(store.resolve("sharedChangeSets/lab.zip"), "shared");
        write(store.resolve("sharedChangeSets/.git/HEAD"), "ref: refs/heads/shared");
        write(store.resolve("localChangeSets/conversation.zip"), "local");
        write(store.resolve("fileChangeSets/document.zip"), "of a file");
        write(store.resolve("preferences/preferences.xml"), "my windows");

        Path copy = StoreCopy.copy(store, "  pizza-teaching ");

        assertThat(copy).isEqualTo(solor.resolve("pizza-teaching"));
        assertThat(copy.resolve("rocks/CURRENT")).hasContent("data");
        assertThat(copy.resolve("changeSets/src/main/resources/mine.zip")).hasContent("mine");
        assertThat(copy.resolve("changeSets/.git/HEAD")).as("repositories travel with their history")
                .hasContent("ref: refs/heads/main");
        assertThat(copy.resolve("sharedChangeSets/lab.zip")).hasContent("shared");
        assertThat(copy.resolve("sharedChangeSets/.git/HEAD")).hasContent("ref: refs/heads/shared");
        assertThat(copy.resolve("localChangeSets/conversation.zip")).hasContent("local");
        assertThat(copy.resolve("fileChangeSets/document.zip")).as("a copy is everything").hasContent("of a file");
        assertThat(copy.resolve("preferences/preferences.xml")).hasContent("my windows");
        assertThat(store.resolve("changeSets/src/main/resources/mine.zip")).hasContent("mine");
        assertThat(solor.resolve("pizza-teaching" + StoreCopy.PARTIAL_SUFFIX)).doesNotExist();

        write(copy.resolve("changeSets/src/main/resources/only-here.zip"), "the copy's own");
        assertThat(store.resolve("changeSets/src/main/resources/only-here.zip")).as("separate copies").doesNotExist();
    }

    @Test
    void aCopyThatIsGivenAPurposeIsATrialCopyAndACopyOfOneIsNotOneByInheritance() throws IOException {
        Path store = solor.resolve("pizza-kb");
        write(store.resolve("rocks/CURRENT"), "data");
        TrialCopy.Note note = TrialCopy.made("a trial of the upgrade", Instant.parse("2026-12-04T22:30:00Z"), "Test Person", "pizza-kb");

        Path trial = StoreCopy.copy(store, "pizza-trial", Optional.of(note));
        Path ofATrial = StoreCopy.copy(trial, "pizza-plain");

        assertThat(TrialCopy.read(trial)).contains(note);
        assertThat(trial.resolve("rocks/CURRENT")).hasContent("data");
        assertThat(TrialCopy.read(store)).as("the folder that was copied is as it was").isEmpty();
        assertThat(ofATrial.resolve("rocks/CURRENT")).hasContent("data");
        assertThat(ofATrial.resolve(TrialCopy.FILE)).as("a copy with no answer is an ordinary copy").doesNotExist();
    }

    @Test
    void theCopyByBytesIsWhatAVolumeThatCannotCloneGets() throws IOException {
        Path store = solor.resolve("pizza-kb");
        write(store.resolve("rocks/CURRENT"), "data");

        StoreCopy.copyTree(store, solor.resolve("by-bytes"));

        assertThat(solor.resolve("by-bytes/rocks/CURRENT")).hasContent("data");
    }

    @Test
    void namesAreSuggestedFreeAndRefusedWhenTakenOrTheDashboardsOwn() throws IOException {
        Path store = solor.resolve("pizza-kb");
        Files.createDirectories(store);
        assertThat(StoreCopy.suggestedName(store)).isEqualTo("pizza-kb Copy");
        Files.createDirectories(solor.resolve("pizza-kb Copy"));
        assertThat(StoreCopy.suggestedName(store)).isEqualTo("pizza-kb Copy 2");
        Files.createDirectories(solor.resolve("pizza-kb Copy 2"));
        assertThat(StoreCopy.suggestedName(store)).isEqualTo("pizza-kb Copy 3");
        assertThat(KnowledgeBaseFamily.familyName("pizza-kb Copy 2")).as("a copy is the same knowledge base")
                .isEqualTo("pizza-kb");
        assertThat(StoreCopy.nameProblem(store, "pizza-kb Copy")).hasValueSatisfying(why -> assertThat(why).contains("already"));
        assertThat(StoreCopy.nameProblem(store, "")).isPresent();
        assertThat(StoreCopy.nameProblem(store, "a/b")).isPresent();
        assertThat(StoreCopy.nameProblem(store, ".hidden")).isPresent();
        assertThat(StoreCopy.nameProblem(store, "x.upgrade")).isPresent();
        assertThat(StoreCopy.nameProblem(store, "x.previous")).isPresent();
        assertThat(StoreCopy.nameProblem(store, "pizza-teaching")).isEmpty();
        assertThatThrownBy(() -> StoreCopy.copy(store, "pizza-kb Copy")).isInstanceOf(IOException.class);
    }

    @Test
    void aStoreOpenInKometOrBeingWrittenIsNotCopied() throws IOException {
        Path store = solor.resolve("pizza-kb");
        write(store.resolve("changeSets/src/main/resources/Author ike-cs.spool"), "being written");
        KnowledgeBase copy = new KnowledgeBase("pizza-kb", store, StoreKind.ROCKS, 10, Optional.empty(), Map.of(),
                Instant.parse("2026-11-01T00:00:00Z"));

        List<String> refusals = StoreCopy.refusals(copy, List.of(new HeapSizing.Running(4242, Optional.of(store), 1, 0)));

        assertThat(refusals).hasSize(2);
        assertThat(refusals.get(0)).contains("is open in Komet. Quit Komet");
        assertThat(refusals.get(1)).contains("still writing");
    }

    @Test
    void aStoreWhoseSharedOrLocalChangeSetsAreBeingWrittenIsNotCopied() throws IOException {
        Path store = solor.resolve("pizza-kb");
        Path shared = Path.of("sharedChangeSets", "Lab documents [abc] Author ike-cs.spool");
        Path local = Path.of("localChangeSets", "Conversation journal module [abc] Author ike-cs.spool");
        write(store.resolve(shared), "being written");
        write(store.resolve(local), "being written");
        KnowledgeBase copy = new KnowledgeBase("pizza-kb", store, StoreKind.ROCKS, 10, Optional.empty(), Map.of(),
                Instant.parse("2026-11-01T00:00:00Z"));

        assertThat(StoreCopy.refusals(copy, List.of()).stream().map(Names::plain)).containsExactly(
                "Komet is still writing " + shared + "; quit it first.",
                "Komet is still writing " + local + "; quit it first.");
    }

    private static void write(Path file, String text) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
    }
}
