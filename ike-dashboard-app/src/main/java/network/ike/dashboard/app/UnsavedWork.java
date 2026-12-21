/*
 * Copyright © 2026 Knowledge Graphlet / IKE Network
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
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
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * What in a store is saved nowhere else, read before the store goes to the Trash (KEC, 2026-11-08: "Can't you
 * tell if there is unsaved changes? i.e. change sets not synchronized with git"). For each git repository in the
 * store: files not committed, commits not pushed, and history with no remote at all; and change sets in no
 * repository. Those of local data are counted apart from the rest. They are in no repository by design, so they are
 * only ever in this folder, and no sync would change that (IKE-Network/ike-issues#1313). The change sets of
 * documents saved in files are not counted, because those files contain the documents. Read from the repositories'
 * own files, with no network: "not pushed" is as of the last push or fetch from this machine.
 */
public final class UnsavedWork {

    /** What the name of a change set's file ends with. */
    static final String CHANGE_SET_SUFFIX = ".zip";

    /** The folders change sets are kept in. */
    private static final List<String> CHANGE_SET_FOLDERS = StoreUpgrade.CHANGE_SET_FOLDERS;

    /**
     * What a store contains that is saved nowhere else, and whether that could be read.
     *
     * @param findings   each thing not saved, one sentence each, empty when everything is
     * @param repositories how many git repositories the store has
     * @param readable   {@code false} when git could not be found to read them
     */
    public record Report(List<String> findings, int repositories, boolean readable) {

        /**
         * Whether everything in the store is saved elsewhere, as far as could be read.
         *
         * @return {@code true} when nothing was found unsaved and the repositories could be read
         */
        public boolean saved() {
            return readable && findings.isEmpty();
        }
    }

    private UnsavedWork() {
    }

    /**
     * What Move to Trash says: for each folder, what in it is saved nowhere else, or that everything is. The
     * window shows it before it asks, and the command line refuses with it.
     *
     * @param reports each folder with what was read of it, in the order they are named
     * @return the words
     */
    static String trashText(java.util.Map<KnowledgeBase, Report> reports) {
        StringBuilder text = new StringBuilder();
        boolean several = reports.size() > 1;
        boolean unsaved = false;
        for (java.util.Map.Entry<KnowledgeBase, Report> entry : reports.entrySet()) {
            Report report = entry.getValue();
            String folder = Names.of(entry.getKey().name());
            if (!report.findings().isEmpty()) {
                unsaved = true;
                text.append(several ? folder + " has work that is saved nowhere else:\n"
                        : "This folder has work that is saved nowhere else:\n");
                report.findings().forEach(finding -> text.append("• ").append(finding).append('\n'));
                text.append('\n');
            } else if (several) {
                text.append(folder).append(report.repositories() > 0
                        ? ": every change is committed and pushed.\n" : ": no change sets of yours.\n");
            } else {
                text.append(report.repositories() > 0
                        ? "Every change in its git repositories is committed and pushed, so nothing is lost.\n\n"
                        : "It has no change sets of yours.\n\n");
            }
        }
        if (several && !unsaved) {
            text.append('\n');
        }
        if (unsaved) {
            text.append("That work goes to the ").append(Finder.trashName()).append(" with the folder. You can restore it")
                    .append(" from the ").append(Finder.trashName()).append(" if you need it.\n\n");
        }
        text.append("The disk space is freed when you empty the ").append(Finder.trashName()).append('.');
        return text.toString();
    }

    /**
     * Reads a store's repositories and change sets.
     *
     * @param git   the git command, if one was found
     * @param store the store's folder
     * @return what is saved nowhere else
     */
    public static Report of(Optional<RepositorySync.Git> git, Path store) {
        return of(git, store, changeSet -> true);
    }

    /**
     * Reads what a copy contains that is saved nowhere else and is not in the folder it was copied from
     * either: what a reset of a trial copy puts at stake ({@link StoreReset}; KEC, 2026-12-20), since the
     * new copy has everything that folder has. A change set is immutable and named once, so one at the same
     * place in both folders is the same change set, and is not counted. A git repository is reported as it
     * is in the copy, whatever the other folder's is like: its work is told apart by its history, not by
     * its files' names.
     *
     * @param git    the git command, if one was found
     * @param store  the copy's folder
     * @param source the folder it was copied from
     * @return what is saved nowhere else, the other folder included
     */
    public static Report since(Optional<RepositorySync.Git> git, Path store, Path source) {
        return of(git, store, changeSet -> !Files.isRegularFile(source.resolve(changeSet.toString())));
    }

    /** Reads a store's repositories, and those of its change sets in no repository that are counted. */
    private static Report of(Optional<RepositorySync.Git> git, Path store, java.util.function.Predicate<Path> counted) {
        List<RepositorySync.Repository> repositories;
        try {
            repositories = RepositorySync.find(store);
        } catch (IOException e) {
            return new Report(List.of("Its folders could not be read: " + e.getMessage() + "."), 0, false);
        }
        List<String> findings = new ArrayList<>();
        List<Path> outside = changeSetsOutside(store, repositories).stream().filter(counted).toList();
        int local = (int) outside.stream().filter(UnsavedWork::isLocal).count();
        int others = outside.size() - local;
        if (others > 0) {
            findings.add(others + (others == 1 ? " change set is" : " change sets are")
                    + " in no git repository, so " + (others == 1 ? "it is" : "they are") + " only in this folder.");
        }
        if (local > 0) {
            findings.add(local + (local == 1 ? " change set of local data is" : " change sets of local data are")
                    + " only in this folder. Local data, such as a conversation with the assistant, does not sync with the"
                    + " knowledge base.");
        }
        if (repositories.isEmpty()) {
            return new Report(List.copyOf(findings), 0, true);
        }
        if (git.isEmpty()) {
            findings.add("git was not found, so the dashboard cannot tell whether its "
                    + (repositories.size() == 1 ? "repository is" : repositories.size() + " repositories are") + " saved.");
            return new Report(List.copyOf(findings), repositories.size(), false);
        }
        List<RepositorySync.Status> statuses = repositories.stream()
                .map(repository -> RepositorySync.local(git.get(), repository)).toList();
        findings.addAll(describe(statuses));
        return new Report(List.copyOf(findings), repositories.size(), true);
    }

    /**
     * Each repository's unsaved work in words.
     *
     * @param statuses the repositories' states from their files
     * @return one sentence for each thing not saved
     */
    static List<String> describe(List<RepositorySync.Status> statuses) {
        List<String> findings = new ArrayList<>();
        for (RepositorySync.Status status : statuses) {
            String name = Names.of(status.repository().folder().getFileName());
            if (!status.problem().isBlank() && status.remote() == RepositorySync.Remote.UNKNOWN) {
                findings.add(name + " could not be read by git: " + status.problem() + ".");
                continue;
            }
            if (status.uncommitted() > 0) {
                findings.add(name + " has " + Notices.plural(status.uncommitted(), "file", "files") + " not committed.");
            }
            if (status.remote() == RepositorySync.Remote.NONE) {
                findings.add(name + " has no remote, so its history is only in this folder.");
            } else if (status.ahead() > 0) {
                findings.add(name + " has " + Notices.plural(status.ahead(), "commit", "commits") + " not pushed.");
            }
        }
        return findings;
    }

    /** Whether a change set is one of local data: in a local folder, or set aside from one by an upgrade. */
    private static boolean isLocal(Path changeSet) {
        Path folder = changeSet.getName(0);
        if (folder.toString().equals(RefusedChangeSets.UNPROCESSED_FOLDER) && changeSet.getNameCount() > 1) {
            folder = changeSet.getName(1);
        }
        return StoreUpgrade.LOCAL_CHANGE_SET_FOLDERS.contains(folder.toString());
    }

    /** Change-set files in the store that no repository contains, relative to the store. */
    private static List<Path> changeSetsOutside(Path store, List<RepositorySync.Repository> repositories) {
        List<Path> outside = new ArrayList<>();
        for (String folder : CHANGE_SET_FOLDERS) {
            Path changeSets = store.resolve(folder);
            if (!Files.isDirectory(changeSets)) {
                continue;
            }
            try (Stream<Path> files = Files.walk(changeSets)) {
                files.filter(Files::isRegularFile)
                        .filter(file -> file.getFileName().toString().endsWith(CHANGE_SET_SUFFIX))
                        .filter(file -> repositories.stream().noneMatch(repository -> file.startsWith(repository.folder())))
                        .map(store::relativize)
                        .forEach(outside::add);
            } catch (IOException e) {
                // A folder that cannot be walked is reported by git, or not at all; it is not counted here.
            }
        }
        return outside;
    }
}
