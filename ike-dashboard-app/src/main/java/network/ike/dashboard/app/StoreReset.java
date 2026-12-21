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

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Resets a trial copy (KEC, 2026-12-20; IKE-Network/ike-issues#1491): a new copy of the folder it was
 * copied from takes its place, and the folder as it was moves to the Trash, where it can still be restored.
 * A trial copy is made to try one thing, or to show one thing, and a reset puts it back where the trial or
 * the demonstration starts, from the dashboard, with no script.
 *
 * <p>Only a trial copy whose small file names the folder it was copied from can be reset, and only while
 * that folder is still beside it ({@link #source}): a folder that was marked as a trial copy after it was
 * made has no such name. The new copy is made whole, under a name the dashboard does not list, before
 * anything else changes, so a reset that cannot copy leaves the folder as it was. Its small file says what
 * the old one said the copy is for, with the date of the reset and who reset it.
 *
 * <p>What the dashboard keeps for a folder by its name (the memory it opens with, who Komet opens as) stays,
 * since the new copy has the name of the old one.
 *
 * <p>Plain Java, with no JavaFX, so the command {@code reset} runs with no window.
 */
final class StoreReset {

    private StoreReset() {
    }

    /**
     * The folder a trial copy was copied from, when its small file names one and that folder is still beside
     * the copy.
     *
     * @param copy the trial copy
     * @param note what its small file says
     * @return the folder a reset copies; empty when the file names none, or the folder is not there
     */
    static Optional<Path> source(Path copy, TrialCopy.Note note) {
        Path folder = copy.toAbsolutePath().normalize();
        return note.source()
                .filter(name -> !name.contains("/") && !name.contains("\\") && !name.equals("..") && !name.equals("."))
                .map(folder::resolveSibling)
                .filter(source -> !source.equals(folder) && Files.isDirectory(source));
    }

    /**
     * Why a folder cannot be reset now, each with what to do; empty when it can. A folder that is no trial
     * copy, or whose file names no folder that is still there, has nothing to be reset from. A folder open
     * in a Komet would lose what that Komet has not written, and the folder it is copied from, open in a
     * Komet, would be copied half-way.
     *
     * @param copy    the folder
     * @param note    what its small file says, when it is a trial copy
     * @param running the Komets running on this machine
     * @return the refusals
     * @throws IOException if a folder cannot be read
     */
    static List<String> refusals(KnowledgeBase copy, Optional<TrialCopy.Note> note, List<HeapSizing.Running> running)
            throws IOException {
        String name = Names.of(copy.name());
        if (note.isEmpty()) {
            return List.of(name + " is not a trial copy, so nothing says which folder it would be reset from."
                    + " A folder is reset from the one it was copied from, with an answer to What is it for?");
        }
        if (note.get().source().isEmpty()) {
            return List.of(name + " was marked as a trial copy after it was made, so nothing says which folder it"
                    + " was copied from. It cannot be reset.");
        }
        Optional<Path> source = source(copy.path(), note.get());
        if (source.isEmpty()) {
            return List.of(name + " was copied from " + Names.of(note.get().source().get()) + ", which is no longer in "
                    + Names.of(copy.path().toAbsolutePath().normalize().getParent()) + ". It cannot be reset.");
        }
        List<String> refusals = new ArrayList<>(StoreCopy.refusals(copy, running));
        if (Files.exists(partial(copy.path()))) {
            refusals.add("A copy named " + name + " is still being made. Try again when it is done.");
        }
        refusals.addAll(StoreCopy.refusals(KnowledgeBaseScanner.inspect(source.get()), running));
        return List.copyOf(refusals);
    }

    /**
     * Resets a trial copy: copies the folder it was copied from, moves the trial copy as it is to the Trash,
     * and gives the new copy its name.
     *
     * @param copy  the trial copy
     * @param note  what its small file says
     * @param now   the time of the reset, which the new copy's small file has as the day it was made
     * @param maker who resets it, as the small file names a maker ({@link TrialCopy#maker})
     * @param trash moves the folder as it was to the Trash
     * @return the folder, which is the new copy now
     * @throws IOException          if the copy cannot be made, in which case the folder is as it was; or if
     *                              the new copy cannot take the name, in which case the message says where
     *                              it is
     * @throws InterruptedException if the wait for the move to the Trash is interrupted
     */
    static Path reset(Path copy, TrialCopy.Note note, Instant now, String maker, WindowCommands.Trash trash)
            throws IOException, InterruptedException {
        Path folder = copy.toAbsolutePath().normalize();
        Path source = source(folder, note).orElseThrow(() -> new IOException(Names.of(folder.getFileName())
                + " has no folder beside it to be reset from."));
        Path partial = partial(folder);
        if (Files.exists(partial)) {
            throw new IOException("A copy named " + Names.of(folder.getFileName()) + " is still being made.");
        }
        try {
            StoreCopy.fill(source, partial, Optional.of(
                    TrialCopy.made(note.purpose(), now, maker, source.getFileName().toString())));
            trash.move(List.of(folder));
        } catch (IOException | InterruptedException | RuntimeException e) {
            StoreUpgrade.deleteTree(partial);
            throw e;
        }
        try {
            Files.move(partial, folder, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            // The folder as it was is in the Trash by now, so the new copy is kept, and the person is told where.
            throw new IOException("The new copy of " + Names.of(source.getFileName()) + " could not take the name "
                    + Names.of(folder.getFileName()) + ": " + e.getMessage() + ". It is whole, in " + partial
                    + "; rename it by hand. The folder as it was is in the " + Finder.trashName() + ".", e);
        }
        return folder;
    }

    /**
     * What a reset says before it is done: what moves to the Trash, what takes its place, and what in the
     * trial copy is saved nowhere else, the folder it was copied from included. The window shows it before
     * it asks, and the command line refuses with it when there is such work.
     *
     * @param copy   the trial copy's name
     * @param source the name of the folder it was copied from
     * @param since  what the copy has that is saved nowhere else ({@link UnsavedWork#since})
     * @return the words
     */
    static String text(String copy, String source, UnsavedWork.Report since) {
        StringBuilder text = new StringBuilder();
        text.append(Names.of(copy)).append(" as it is now moves to the ").append(Finder.trashName())
                .append(", and a new copy of ").append(Names.of(source)).append(" takes its name, with the change sets,")
                .append(" preferences and repositories of ").append(Names.of(source)).append(".\n\n");
        text.append("Everything done in ").append(Names.of(copy)).append(" since it was copied goes to the ")
                .append(Finder.trashName()).append(" with it");
        if (since.findings().isEmpty()) {
            text.append(".\n\n");
        } else {
            text.append(". That includes work that is saved nowhere else:\n");
            since.findings().forEach(finding -> text.append("• ").append(finding).append('\n'));
            text.append('\n');
        }
        text.append("You can restore the folder from the ").append(Finder.trashName()).append(" if you need it.")
                .append(" The disk space is freed when you empty the ").append(Finder.trashName()).append('.');
        return text.toString();
    }

    /** The name a new copy has until it is whole and the folder as it was is out of the way. */
    private static Path partial(Path copy) {
        Path folder = copy.toAbsolutePath().normalize();
        return folder.resolveSibling(folder.getFileName() + StoreCopy.PARTIAL_SUFFIX);
    }
}
