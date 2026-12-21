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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A reset of a trial copy (KEC, 2026-12-20): a new copy of the folder it was copied from takes its place,
 * and nothing is lost on the way.
 */
class StoreResetTest {

    private static final Instant MADE = Instant.parse("2026-12-19T18:00:00Z");
    private static final Instant RESET = Instant.parse("2026-12-20T23:30:00Z");

    @TempDir
    Path solor;

    @Test
    void aTrialCopyIsResetFromTheFolderItsFileNamesWhileThatFolderIsBesideIt() throws IOException {
        Path source = store("pizza-kb");
        Path copy = StoreCopy.copy(source, "pizza-demo", java.util.Optional.of(TrialCopy.made("a demonstration", MADE, "Test Person", "pizza-kb")));

        assertThat(StoreReset.source(copy, TrialCopy.read(copy).orElseThrow())).contains(source);
        assertThat(StoreReset.source(copy, TrialCopy.marked("the course", MADE, "Test Person")))
                .as("a folder that was marked later names no folder").isEmpty();
        assertThat(StoreReset.source(copy, TrialCopy.made("x", MADE, "Test Person", "pizza-gone")))
                .as("the folder is no longer there").isEmpty();
        assertThat(StoreReset.source(copy, TrialCopy.made("x", MADE, "Test Person", "pizza-demo")))
                .as("a folder is not reset from itself").isEmpty();
        Files.createDirectories(solor.resolve("inner/pizza-kb"));
        assertThat(StoreReset.source(copy, TrialCopy.made("x", MADE, "Test Person", "inner/pizza-kb")))
                .as("the file names a folder beside the copy, never a path").isEmpty();
        assertThat(StoreReset.source(copy, TrialCopy.made("x", MADE, "Test Person", "..")))
                .as("nor the folder they are both in").isEmpty();
    }

    @Test
    void theNewCopyHasEverythingOfTheFolderItIsCopiedFromAndSaysWhatTheOldOneWasFor() throws Exception {
        Path source = store("pizza-kb");
        write(source.resolve("preferences/journals/first.xml"), "as the demonstration starts");
        Path copy = StoreCopy.copy(source, "pizza-demo", java.util.Optional.of(TrialCopy.made("a demonstration", MADE, "Test Person", "pizza-kb")));
        write(copy.resolve("preferences/journals/first.xml"), "as the demonstration ended");
        write(copy.resolve("rocks/answers"), "what was answered");
        List<Path> trashed = new ArrayList<>();

        Path reset = StoreReset.reset(copy, TrialCopy.read(copy).orElseThrow(), RESET, "Test Assistant", paths -> {
            for (Path path : paths) {
                Files.move(path, Files.createDirectories(solor.resolve("trash")).resolve(path.getFileName()));
                trashed.add(path);
            }
        });

        assertThat(reset).isEqualTo(copy);
        assertThat(copy.resolve("rocks/CURRENT")).hasContent("data");
        assertThat(copy.resolve("preferences/journals/first.xml")).hasContent("as the demonstration starts");
        assertThat(copy.resolve("rocks/answers")).doesNotExist();
        assertThat(trashed).containsExactly(copy);
        assertThat(solor.resolve("trash/pizza-demo/rocks/answers")).as("the folder as it was can be restored")
                .hasContent("what was answered");
        TrialCopy.Note note = TrialCopy.read(copy).orElseThrow();
        assertThat(note).isEqualTo(TrialCopy.made("a demonstration", RESET, "Test Assistant", "pizza-kb"));
        assertThat(TrialCopy.read(source)).isEmpty();
        assertThat(solor.resolve("pizza-demo" + StoreCopy.PARTIAL_SUFFIX)).doesNotExist();
    }

    @Test
    void aResetThatCannotMoveTheFolderToTheTrashLeavesItAsItWas() throws Exception {
        Path source = store("pizza-kb");
        Path copy = StoreCopy.copy(source, "pizza-demo", java.util.Optional.of(TrialCopy.made("a demonstration", MADE, "Test Person", "pizza-kb")));
        write(copy.resolve("rocks/answers"), "what was answered");
        TrialCopy.Note note = TrialCopy.read(copy).orElseThrow();

        assertThatThrownBy(() -> StoreReset.reset(copy, note, RESET, "Test Person", paths -> {
            throw new IOException("the Trash is not there");
        })).isInstanceOf(IOException.class).hasMessage("the Trash is not there");

        assertThat(copy.resolve("rocks/answers")).hasContent("what was answered");
        assertThat(TrialCopy.read(copy)).contains(note);
        assertThat(solor.resolve("pizza-demo" + StoreCopy.PARTIAL_SUFFIX)).as("the new copy that was not needed is removed")
                .doesNotExist();
    }

    @Test
    void aCopyStillBeingMadeUnderTheNameIsNotWrittenOver() throws Exception {
        Path source = store("pizza-kb");
        Path copy = StoreCopy.copy(source, "pizza-demo", java.util.Optional.of(TrialCopy.made("a demonstration", MADE, "Test Person", "pizza-kb")));
        Path partial = Files.createDirectories(solor.resolve("pizza-demo" + StoreCopy.PARTIAL_SUFFIX));
        write(partial.resolve("half"), "half a copy");
        KnowledgeBase folder = KnowledgeBaseScanner.inspect(copy);

        assertThat(StoreReset.refusals(folder, TrialCopy.read(copy), List.of()))
                .containsExactly("A copy named " + Names.of("pizza-demo") + " is still being made. Try again when it is done.");
        assertThatThrownBy(() -> StoreReset.reset(copy, TrialCopy.read(copy).orElseThrow(), RESET, "Test Person", paths -> { }))
                .isInstanceOf(IOException.class);
        assertThat(partial.resolve("half")).hasContent("half a copy");
        assertThat(copy.resolve("rocks/CURRENT")).hasContent("data");
    }

    /** A folder the dashboard reads as a Rocks knowledge base. */
    private Path store(String name) throws IOException {
        Path store = solor.resolve(name);
        write(store.resolve("rocks/CURRENT"), "data");
        return store;
    }

    private static void write(Path file, String text) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
    }
}
