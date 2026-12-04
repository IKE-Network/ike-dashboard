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
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Properties;

/**
 * A trial copy: a copy of a folder of a knowledge base that is made to try one thing (KEC, 2026-12-03,
 * addition 4 of decision 25 of the {@code dev-ike-dashboard} topic; IKE-Network/ike-issues#1428). A copy
 * that is given an answer to <em>What is it for?</em> is a trial copy, and the dashboard writes a small
 * file in it, {@value #FILE}: the purpose, the date, the person or the assistant who made it, and the
 * folder it came from. A copy that was made before is marked as one from its menu, and its file has the
 * date it was marked, since nothing in a folder says when it was copied.
 *
 * <p>The file is the only thing that makes a folder a trial copy. The dashboard never decides from a
 * folder's name that it is one.
 *
 * <p>Plain Java, with no JavaFX, so the command {@code copy} writes the file with no window.
 */
final class TrialCopy {

    /** The small file, at the top of the folder. */
    static final String FILE = ".ike-trial-copy.properties";

    /** The age from which the notice counts a trial copy. */
    static final Duration OLD = Duration.ofDays(14);

    /** That age in words. */
    static final String OLD_WORDS = "two weeks";

    /** The most characters of what a trial copy is for: a few words, not a paragraph. */
    static final int PURPOSE_LENGTH = RunningKomets.PURPOSE_LENGTH;

    private static final String PURPOSE = "purpose";
    private static final String MADE = "made";
    private static final String MARKED = "marked";
    private static final String MAKER = "maker";
    private static final String SOURCE = "source";

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    private TrialCopy() {
    }

    /** What the date in the file is the date of. */
    enum Dated {
        /** The copy was made by the dashboard then. */
        MADE,
        /** A folder that was made before was marked as a trial copy then. */
        MARKED
    }

    /**
     * What the small file says.
     *
     * @param purpose what the copy is for, in a few words
     * @param dated   whether the date is when the copy was made or when it was marked
     * @param when    the date
     * @param maker   the person or the assistant who made the copy, or who marked it
     * @param source  the folder it was copied from, when the dashboard made the copy
     */
    record Note(String purpose, Dated dated, Instant when, String maker, Optional<String> source) {

        /**
         * How long ago the copy was made, or marked.
         *
         * @param now the time it is read at
         * @return the age
         */
        Duration age(Instant now) {
            return Duration.between(when, now);
        }

        /**
         * Whether the notice counts the copy.
         *
         * @param now the time it is read at
         * @return {@code true} from {@link #OLD} on
         */
        boolean old(Instant now) {
            return age(now).compareTo(OLD) >= 0;
        }

        /**
         * The day of the date, as a list shows it.
         *
         * @param zone the time zone the person reads it in
         * @return such as {@code 2026-12-04}
         */
        String day(ZoneId zone) {
            return DAY.withZone(zone).format(when);
        }

        /**
         * The date with the word that says what it is the date of.
         *
         * @param zone the time zone the person reads it in
         * @return such as {@code made 2026-12-04} or {@code marked 2026-12-04}
         */
        String dateText(ZoneId zone) {
            return (dated == Dated.MADE ? "made " : "marked ") + day(zone);
        }

        /**
         * The whole note as sentences, for the folder's own panel and a command's reply.
         *
         * @param zone the time zone the person reads the date in
         * @return such as {@code Trial copy for: a check of the upgrade. Made 2026-12-04 by Keith E Campbell, from pizza-kb.}
         */
        String text(ZoneId zone) {
            return "Trial copy for: " + purpose + ". " + (dated == Dated.MADE ? "Made " : "Marked as a trial copy ") + day(zone)
                    + " by " + maker + source.map(from -> ", from " + from).orElse("") + ".";
        }
    }

    /**
     * A trial copy the dashboard found.
     *
     * @param folder the folder
     * @param note   what its small file says
     */
    record Found(KnowledgeBase folder, Note note) {
    }

    /**
     * The note of a copy the dashboard makes now.
     *
     * @param purpose what the copy is for
     * @param now     the time
     * @param maker   who makes it
     * @param source  the name of the folder it is copied from
     * @return the note
     */
    static Note made(String purpose, Instant now, String maker, String source) {
        return new Note(purpose, Dated.MADE, now, maker, Optional.of(source));
    }

    /**
     * The note of a folder that was made before and is marked now.
     *
     * @param purpose what the copy is for
     * @param now     the time
     * @param maker   who marks it
     * @return the note
     */
    static Note marked(String purpose, Instant now, String maker) {
        return new Note(purpose, Dated.MARKED, now, maker, Optional.empty());
    }

    /**
     * What a person gave as what a copy is for, made ready to keep: its spaces and line ends each made one
     * space.
     *
     * @param given the words as they were given
     * @return the words, or empty when there are none: a copy with no answer is no trial copy
     */
    static Optional<String> purpose(String given) {
        String words = given == null ? "" : given.strip().replaceAll("\\s+", " ");
        return words.isEmpty() ? Optional.empty() : Optional.of(words);
    }

    /**
     * What is wrong with an answer to What is it for?, if anything.
     *
     * @param given the words as they were given
     * @return why they will not do, or empty when they will, an empty answer included
     */
    static Optional<String> purposeProblem(String given) {
        int length = purpose(given).map(String::length).orElse(0);
        return length > PURPOSE_LENGTH ? Optional.of("What it is for takes a few words, " + PURPOSE_LENGTH
                + " characters at most. These are " + length + ".") : Optional.empty();
    }

    /**
     * Who makes a copy, by the name the file of authors gives (decision 22): the person, or the assistant
     * they direct.
     *
     * @param authors   what the file of authors gives
     * @param assistant whether the assistant makes the copy
     * @param user      the name the operating system has for the person, used when there is no file
     * @return the name
     * @throws IllegalStateException when the assistant is asked for and the file names none
     */
    static String maker(Authors.Reading authors, boolean assistant, String user) {
        Optional<Authors> found = authors.found();
        if (assistant) {
            return found.flatMap(Authors::assistant).map(Authors.Author::name).orElseThrow(() -> new IllegalStateException(
                    "by=assistant needs an assistant in the file of authors, " + authors.file() + ". It names none."));
        }
        return found.map(Authors::person).map(Authors.Author::name).orElse(user);
    }

    /**
     * Reads a folder's small file.
     *
     * @param folder the folder
     * @return the note; empty when the folder has no such file, or one that cannot be read as a note
     */
    static Optional<Note> read(Path folder) {
        Path file = folder.resolve(FILE);
        if (!Files.isRegularFile(file)) {
            return Optional.empty();
        }
        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            properties.load(reader);
        } catch (IOException | IllegalArgumentException e) {
            return Optional.empty();
        }
        Optional<String> purpose = purpose(properties.getProperty(PURPOSE));
        boolean made = properties.getProperty(MADE) != null;
        Optional<Instant> when = instant(properties.getProperty(made ? MADE : MARKED));
        if (purpose.isEmpty() || when.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new Note(purpose.get(), made ? Dated.MADE : Dated.MARKED, when.get(),
                Optional.ofNullable(properties.getProperty(MAKER)).map(String::strip).filter(name -> !name.isEmpty()).orElse("nobody named"),
                Optional.ofNullable(properties.getProperty(SOURCE)).map(String::strip).filter(name -> !name.isEmpty())));
    }

    private static Optional<Instant> instant(String text) {
        try {
            return text == null ? Optional.empty() : Optional.of(Instant.parse(text.strip()));
        } catch (DateTimeParseException e) {
            return Optional.empty();
        }
    }

    /**
     * Writes a folder's small file, over one that is there.
     *
     * @param folder the folder
     * @param note   what it says
     * @throws IOException if the file cannot be written
     */
    static void write(Path folder, Note note) throws IOException {
        StringBuilder text = new StringBuilder();
        text.append("# A trial copy: a copy of a folder of a knowledge base, made to try one thing.\n");
        text.append("# The IKE Dashboard writes this file and reads it. Removing it makes the folder an ordinary copy.\n");
        line(text, PURPOSE, note.purpose());
        line(text, note.dated() == Dated.MADE ? MADE : MARKED, note.when().toString());
        line(text, MAKER, note.maker());
        note.source().ifPresent(source -> line(text, SOURCE, source));
        Files.writeString(folder.resolve(FILE), text, StandardCharsets.UTF_8);
    }

    /** One line of the file: a backslash doubled, as the reader of such a file takes one for the start of a code. */
    private static void line(StringBuilder text, String key, String value) {
        text.append(key).append('=').append(value.replace("\\", "\\\\")).append('\n');
    }

    /**
     * Removes a folder's small file, so that a copy of a trial copy is not a trial copy by inheritance.
     *
     * @param folder the folder
     * @throws IOException if the file is there and cannot be removed
     */
    static void remove(Path folder) throws IOException {
        Files.deleteIfExists(folder.resolve(FILE));
    }

    /**
     * The trial copies among some folders, the oldest first.
     *
     * @param folders the folders
     * @return those with a small file that reads as a note
     */
    static List<Found> find(Collection<KnowledgeBase> folders) {
        List<Found> found = new ArrayList<>();
        for (KnowledgeBase folder : folders) {
            if (Files.isDirectory(folder.path())) {
                read(folder.path()).ifPresent(note -> found.add(new Found(folder, note)));
            }
        }
        found.sort(Comparator.comparing((Found copy) -> copy.note().when()).thenComparing(copy -> copy.folder().name()));
        return List.copyOf(found);
    }

    /**
     * The trial copies the notice counts.
     *
     * @param found the trial copies
     * @param now   the time
     * @return those that are {@link #OLD} or older, in the order given
     */
    static List<Found> old(List<Found> found, Instant now) {
        return found.stream().filter(copy -> copy.note().old(now)).toList();
    }
}
