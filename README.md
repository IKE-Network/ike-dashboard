# IKE Dashboard

One window that keeps Komet versions installed side by side and current, keeps the knowledge bases
in `~/Solor` current, and launches any Komet version on any of them as an independent process. It
watches Nexus for knowledge bases and application updates, and updates itself.

The design is the `dev-ike-dashboard` topic in `ike-lab-documents`.

## Download

The newest IKE Dashboard, as an installer like Komet's:

- **Mac with Apple silicon**, signed and notarized:
  <https://github.com/IKE-Network/ike-dashboard/releases/latest/download/IKE-Dashboard-osx-aarch64.pkg>.
  Open it and follow the installer, which puts `IKE Dashboard.app` in `/Applications`.
- **Windows (64-bit)**:
  <https://github.com/IKE-Network/ike-dashboard/releases/latest/download/IKE-Dashboard-windows-x86_64.msi>.
  It installs for you alone, with no administrator password, and adds IKE Dashboard to the Start
  menu. It is not signed yet, so SmartScreen may say *Windows protected your PC*: choose *More info*,
  then *Run anyway*.

From then on it updates itself (see [Self-update](#self-update)). The links never change, and
<https://ike.network/dashboard> is the page to send people to.
[Releases](https://github.com/IKE-Network/ike-dashboard/releases) keeps the older versions.

## Modules

- `ike-dashboard-download`: Maven repository access with the JDK and SLF4J alone (Nexus search,
  `maven-metadata.xml` versions, `settings.xml` proxies and servers, platform trust, and the
  resumable download and unpack of a classified artifact through the local repository). Copied from
  Komet's `artifact-resolution` module (`ikmdev/komet`, Apache 2.0); see `NOTICE`.

- `ike-dashboard-journal`: the usage journal beside a local repository (`.ike-usage.journal`), which
  files were used, by which tool, on which day. JDK only, Java 21.
- `ike-dashboard-maven-extension`: a Maven core extension that records, at the end of every build,
  the files of the local repository the build resolved. It never deletes and never fails a build;
  `-Dike.usageJournal.skip=true` turns it off. Java 21, so any Maven JVM loads it. Enabled
  user-wide in `~/.m2/extensions.xml`:

  ```xml
  <extensions>
      <extension>
          <groupId>network.ike.dashboard</groupId>
          <artifactId>ike-dashboard-maven-extension</artifactId>
          <version>1-SNAPSHOT</version>
      </extension>
  </extensions>
  ```

- `ike-dashboard-app`: the window. It lists the knowledge bases in `~/Solor` with what each store
  says about itself, asks Nexus whether a newer build is deployed, lists the Komet versions
  installed, and opens a knowledge base in a chosen Komet as an independent process. Also a headless
  `DashboardCommand` (`list`, `check`, `notices`, `komets`, `download <g:a:v> <classifier>`,
  `projects`, `kb-draft <name> [property=value …]`, `kb-new <name> [property=value …]`,
  `kb-remote-draft <project> <git-url>`, `kb-remote <project> <git-url>`,
  `ws-new <name> [groupId]`, `ws-add <working-set> <project>`, `ws-remove <working-set> <member>`,
  `changes-remote-check <folder> <git-url>`, `changes-remote <folder> <git-url>`,
  `preferences-remote-check <folder> <git-url>`, `preferences-remote <folder> <git-url>`,
  `preferences-send <folder>`, `authors`,
  `dashboard-latest`, `self-update [application]`). The window has three views, one switch across its top:
  *Knowledge Bases*, the list and the chosen one's detail, and *Notices*, the first screen, across the
  window: one card per finding of its checks (newer builds, knowledge bases not yet downloaded, a newer
  Komet, a newer dashboard, the sync state of the git repositories inside each store), work at risk
  first, each with one action, and Show for a card about one knowledge base
  (`IKE-Network/ike-issues#1357`). *Komet*, between them, lists every installed Komet with where it is and what it is used for, and
  moves old ones to the Trash, one at a time or all the older ones together; it refuses a running Komet and names
  any knowledge base no remaining Komet could open (`IKE-Network/ike-issues#1363`). Above that list, *Running*
  lists every Komet running on the computer, whoever started it, and is read again every five seconds
  (`IKE-Network/ike-issues#1425`). *Quit…* on a row asks that Komet to quit, as its own Quit does
  (`IKE-Network/ike-issues#1427`). Below the list, *Developer options* is a setting the dashboard keeps:
  with it on, an Open row offers *with the UI driver* (`IKE-Network/ike-issues#1429`). Each knowledge base opens in the
  Komet chosen beside its Open button: *Latest Komet*, which follows each new install, or one installed version,
  pinned until changed and kept in the `kometPins` preferences (`IKE-Network/ike-issues#1365`).
  A dialog names the copy it acts on by its folder (`solor-gudid-kb in ~/Solor`), since a knowledge base can
  have several copies, and the window's and every dialog's words can be selected and copied, read-only, with
  file, folder and path names in bold (`IKE-Network/ike-issues#1358`, `#1359`, `#1361`). A store is open in a
  Komet while a process holds its `lucene/write.lock` (the file itself stays after Komet closes); Upgrade,
  Reinstall, Copy and Move to Trash refuse such a store up front. The same knowledge base may be in several folders, each with its own
  change sets and its own reason for being, and each is upgraded on its own: the detail shows the newest, and
  its *Other copies* table offers *Upgrade…* for every folder behind the newest build. *Copy to a new folder…*,
  on any folder's menu, copies the whole folder beside it under a name you give, cloned on macOS
  (`IKE-Network/ike-issues#1360`).

  A store has three operations (decision 20 of `dev-ike-dashboard`). *Upgrade* brings it to the newest
  build in place: the build downloads into `<store>.upgrade` beside it, the change-set folders, the
  preferences and every git repository in the store are carried into it, a Komet from 26.1107.1831 on
  checks with no window (`--load-change-sets`) that it opens and loads every change set, and the two
  folders swap by rename; the old build, confirmed replaced, goes to the Trash, which is the way back. The change-set
  folders are those of knowledge (`changeSets`), shared data (`sharedChangeSets`) and local data (`localChangeSets`,
  earlier `instanceChangeSets`), and the one for change sets set aside. The change sets of documents saved in files
  (`fileChangeSets`, earlier `ephemeralChangeSets`) stay behind, because Komet reads those documents from their files
  again (`IKE-Network/ike-issues#1313`). When some change sets do not load, the dashboard says
  what each contains, who packaged it and why it was refused, and the person cancels the upgrade or
  sets them aside in `unprocessedChangeSets/`, which Komet never reads and later upgrades carry along
  (`IKE-Network/ike-issues#1356`); a change set in a git repository with a remote is never moved out.
  Transfers run three at a time, one check in Komet at a time (`IKE-Network/ike-issues#1354`). Every
  failure leaves the store as it was. A store that is itself a git repository is not upgraded, because the upgrade
  could not keep that repository. When the dashboard stops during an upgrade, work can stay in `<store>.upgrade`;
  the next upgrade does not start, and says which work to move back first. *Reinstall*
  moves the store to the Trash and downloads the newest build under the same name. *Install a new copy*
  unpacks the newest build beside the copy there is, with the version appended. Nothing is ever written
  over. Older change sets are loaded by Komet at open, never rewritten: the dashboard no longer offers a
  change-set upgrade.

  A knowledge base on Nexus is found by its descriptor, under whatever groupId it deploys
  (`IKE-Network/ike-issues#1412`). The
  descriptors (`properties:kb-descriptor`) are searched for with no group named, in the repository the
  dashboard reads through (`ike-restricted`, a group, so Nexus searches its members), so what is found can
  be downloaded. Icons, stores and protobufs are then asked for group by group, only in the groups a
  descriptor was found in and in `network.ike.data`. A zip is never searched for without a group: the
  repository also serves many older archives with the same classifiers and no descriptor, and the dashboard
  lists only knowledge bases that describe themselves.

  A knowledge base that appears on Nexus is announced once. The dashboard keeps which ones it has seen
  (preferences, `known-knowledge-bases`, by groupId and artifactId). What Nexus lists the first time it
  looks was there before, so none of it is new. One that appears later has a card on the Notices screen,
  *New on Nexus*, with Download, until it is downloaded or dismissed, however long ago it was deployed.
  Dismiss names the knowledge base and no deploy, so it holds when the knowledge base is deployed again.
  The others not downloaded are counted in one card, or in their collection's card.

  A notice opens what its action needs inside its own card, not in a dialog or a window of its own. *Upgrade*
  and *Reinstall* show their question there, with *Cancel* and the action's own button. *Browse Nexus* shows
  the Nexus browser there, and the notice's button then reads *Close*. One notice is open at a time. From
  *Get from Nexus…* and from a link to a knowledge base that is not downloaded, which are no notice's, the
  browser still opens in its window.

  The Nexus window is where this is managed. *Status* says *In ~/Solor* of a knowledge base that is here
  and *Dismissed* of one dismissed from Notices. *Dismiss* stops Notices from mentioning the chosen one, and
  *Undo Dismiss* takes that back. It is offered for a knowledge base that is not here and has a database
  Komet opens, since Notices mentions no other. A dismissed knowledge base is still listed and can still
  be downloaded.

  The knowledge bases of the collections it tracks stay at hand whether downloaded or not: the Nexus
  window lists them first, and the Notices screen names the ones not downloaded in a card for each
  collection. A knowledge base is in a collection when its descriptor names one (`collection=`, from
  `ike.kbAssemble.collection`). *Collections*, in the Nexus window, checks the ones to track; they are kept
  in the `collections` preference (comma-separated, under `network/ike/dashboard`), which is `SOLOR` unless
  set, every knowledge base the `solor-kb-ws` pipeline publishes.

  The Nexus window is a tree: each knowledge base holds its Databases (the stores Komet opens), its
  Protobufs (`reasoned-pb`, `unreasoned-pb`, which Komet loads into a store), what it was Built from, and what
  it is Included in. Both come from the descriptors' `input.<n>` entries, which `ike:kb-assemble` writes from
  its inputs. A downloaded protobuf goes into `~/Solor` as `<artifactId>-<deploy>-<classifier>.zip`, and its
  knowledge base's descriptor and icon go beside it in `~/Solor/.ike/protobufs/<zip name>/`, so the
  dashboard manages it as it manages a store. The main window's detail links the same relations.

## Run

```bash
./mvnw install -DskipTests
./mvnw -pl ike-dashboard-app javafx:run
```

The Nexus login is the one given in the window's sign-in (the *Sign in to Nexus* notice, or
*File › Sign in to Nexus…*), which Nexus must accept before it is kept, in the dashboard's preferences
under `network/ike/dashboard/nexus-logins/<server id>` (IKE-Network/ike-issues#1484). Without one, the
dashboard reads the `ike-restricted` login from `~/.m2/settings.xml`, filling `${env.…}` placeholders from the
environment, so run it from a shell that has them.

## The window's actions on the command line

The installed dashboard has a second program beside the one that opens the window, `ike-dashboard`,
which runs the commands of `DashboardCommand` (IKE-Network/ike-issues#1422). On macOS it is inside the
application:

```bash
"$HOME/Applications/IKE Dashboard.app/Contents/MacOS/ike-dashboard" komets
```

A command that is refused ends with status 1 and its reason in one line. Eight commands do what the window
does, with the window's refusals (`WindowCommands`):

```bash
ike-dashboard copy  pizza-kb pizza-trial      # Copy to a new folder…
ike-dashboard copy  pizza-kb pizza-trial for="the new reading view" by=assistant   # … as a trial copy
ike-dashboard open  pizza-trial               # Open, in the Komet the knowledge base is set to
ike-dashboard open  pizza-trial komet=26.1203.1802 assistant=no
ike-dashboard open  pizza-trial for="the new reading view"
ike-dashboard open  pizza-trial driver        # Open, with the UI driver
ike-dashboard trash pizza-trial               # Move to Trash…
ike-dashboard reset pizza-trial               # Reset…, for a trial copy
ike-dashboard komet-trash 26.1016.346         # the Komet tab's Move to Trash…
ike-dashboard komet-install-folder ~/ike-dev/ike-komet-wsr   # Install from a folder…
ike-dashboard running                         # the Komet tab's Running list
ike-dashboard quit 4711                       # the Running list's Quit…
ike-dashboard quit 4711 signal=terminate threads=both   # … and the terminate signal, for a Komet that does not answer
```

- A folder is one in the knowledge-base folder (`~/Solor`), by its name or its path. A command acts on
  no folder anywhere else.
- `open` uses what is kept for the folder: the Komet its knowledge base is set to, else the latest, and
  who Komet opens as. `komet=<version>` and `assistant=yes|no` are used once and are not kept. Komet is
  started as a process of its own, and its author screen opens as it does from the window.
- A command asks nothing. Where the window asks a question, the command refuses, and its refusal contains
  the word that answers the question: `memory=full` or `memory=less` for a knowledge base that does not
  fit in the memory that is free, `unsaved=trash` for a folder with work that is saved nowhere else,
  `unopenable=accept` for a Komet that is the only one to open some knowledge base.
- `open` refuses a folder that a Komet has open. The window leaves that to Komet, which says so in a
  dialog of its own; a command has nobody to read one.
- `open` replies with Komet's log and, except on Windows, Komet's process, the one `running` lists.
- `for=` names what the Komet is started for, in a few words, 80 characters at most
  (`IKE-Network/ike-issues#1425`). `open` gives them to Komet as the system property `ike.started.for`
  and keeps them in no file. `running` and the window's Running list read them from the Komet's command
  line.
- `running` lists the Komets running on this computer, whoever started them, the earliest first. Its
  first line is how many there are. Each line after it is one Komet: the folder it has open, its version,
  when it started, the memory it claims, its process, its driver port when it was given one, and what it
  was started for. A driver port that nothing answers on has *no answer* beside it.

  ```
  1 Komet is running
  pizza-trial  Komet 26.1203.1802  started 2026-12-04 07:15  8 GB heap, 1 GB cache  process 4711  for: the new reading view
  ```

  The rows are made from the computer's list of processes, with no change to Komet. On Windows the JDK
  gives no command line of another process, so a Komet that the dashboard installed is not listed there,
  and the words after `for=` are not kept.

### Quit

*Quit…* on a row of the Running list, and `quit <process>`, ask a Komet to quit
(`IKE-Network/ike-issues#1427`). The process is the number that `open` replies with and `running` prints.

- The dashboard asks, as the Dock's Quit asks an application, and Komet runs its own Quit: it saves its
  journals and their windows, and it closes the knowledge base. Text that is typed into a form and not
  submitted is lost, as it is when a person chooses Quit in Komet.
- The dashboard sends no terminate signal by itself. That was tried on 2026-12-04 on a copy of a knowledge
  base: the knowledge base was closed whole, and a journal made in that session was not listed afterwards.
- The window asks first, and names the Komet by its folder, its process, its start and what it was started
  for. A command asks nothing. `quit` refuses a Komet that was started with no words for what it is for,
  because it may be a person's own, and its refusal contains the word that answers: `for=none`.
- `quit` waits 30 seconds for the Komet to end. A Komet that is showing a question in a window of its own
  quits when the question is answered. Until then `quit` ends with status 1, says that the Komet is still
  running, and sends nothing more.
- The request goes through macOS. On another system the dashboard has no way to ask, and says so.
- A link can never cause a Quit, or the signal below.

#### A Komet that does not answer

For a Komet that is still running after the wait, the dashboard asks whether to send the terminate signal,
with the option of a stack trace of Komet's threads first (`IKE-Network/ike-issues#1438`).

- The window asks in a dialog, where Return leaves the Komet running. A command asks nothing: the refusal
  of `quit` contains the words that answer, `signal=terminate` and `threads=komet|dashboard|both|none`.
  The stack trace says what each of Komet's threads was doing, and it is taken before the signal.
  `quit <process> signal=terminate` still asks first and waits, and sends the signal only to a Komet that
  is still running then.
- The terminate signal lets Komet close the knowledge base, so what is saved in it is kept. Komet does not
  run its own Quit then: a journal that was made in that session is lost, with its windows, and Komet does
  not record which windows were open. Tried on 2026-12-04 on a Komet whose window thread was blocked, and
  on one whose window thread was busy: each ended about one second after the signal, and its knowledge
  base opened again with no error.
- The dashboard sends nothing stronger. A Komet that is still running 30 seconds after the signal is
  reported, and is left running. Windows has no signal that lets a program close what it has open, so the
  dashboard sends none there.
- The stack trace is a file of its own. `threads=komet` writes it beside Komet's logs, named as Komet names
  its logs, by the time: `<time>-threads.log`. The dashboard reads where a Komet writes its logs from that
  Komet's own configuration, the file that `-Dlog4j.configurationFile=` names on its command line, and
  assumes no default. Komet removes what is in that folder after 30 days, the stack trace with its logs.
- `threads=dashboard` writes it in the dashboard's log folder, as `komet-threads-<folder>-<time>.log`.
  `threads=both` writes both files, and `threads=none`, or no `threads=`, takes no stack trace.
- Where the dashboard cannot read where a Komet writes its logs, the file goes in the dashboard's log
  folder, and the reply says so.
- The dashboard gets the text of the threads from the JDK's `jcmd`: the one beside Komet's own `java`
  when Komet's runtime has one, else its own. The installed dashboard has `jcmd` as a third program,
  `ike-dashboard-jcmd`, because an installed Komet has none. A dashboard run from its classes uses the
  `jcmd` of its JDK.
- With no `jcmd` at all, the dashboard sends Komet the quit signal, on which a Java program writes its
  threads to its own output and runs on. That output is a file in the dashboard's log folder for a Komet
  that the dashboard started, and the dashboard takes the text from there. For any other Komet it writes
  no stack trace, and the reply says so.

### The dashboard's log

The dashboard has a log of its own in its log folder, beside the console output of the Komets it starts
(`IKE-Network/ike-issues#1438`): `~/Library/Logs/IKE Dashboard/dashboard-<yyyyMMdd>.log` on macOS.

- It records what the dashboard does and what goes wrong, from the window and from the commands alike:
  the window opening and closing, each line of the window's footer, each refusal, each command with how
  it ended, the reply of a command that changes something, and anything that fails, with where.
- A line is the time, the level, `window` or `command`, the process, and the words, as a line of Komet's
  log is: `17:44:08,297 [INFO ] command 24051 - Command: quit 24031 signal=terminate threads=both`.
- There is one file for each day, and every program of the dashboard adds its lines to it. Komet names a
  log by the time it started. A command is a program that runs for a moment, so a file for each start
  would be one for each command.
- A file is removed 30 days after its day, as Komet removes its logs. Nothing else in the folder is
  removed.

### Trial copies

A trial copy is a copy of a folder that is made to try one thing (`IKE-Network/ike-issues#1428`).

- *Copy to a new folder…* asks *What is it for?* The answer may be left empty. A copy with an answer is a
  trial copy. `copy` takes the same words after `for=`, 80 characters at most.
- The dashboard writes a small file in a trial copy, `.ike-trial-copy.properties`: what the copy is for,
  the date, who made it, and the folder it came from. Who made it is the person of the file of authors.
  `by=assistant` names the assistant of that file instead.
- Only that file makes a folder a trial copy. The dashboard never decides it from a folder's name. A copy
  of a trial copy is an ordinary copy, unless it is given an answer of its own.
- *Mark as a trial copy…*, in a folder's menu, is for a copy that was made before. Its file has the date
  it was marked.
- The folders of a knowledge base show what each trial copy is for. An upgrade moves the small file into
  the new version.
- A notice counts the trial copies that are older than two weeks, with their size. Its list opens inside
  the notice. The ones chosen there are moved to the Trash with the window's own question, which refuses
  a folder that Komet has open and names work that is saved nowhere else. Nothing moves them all at once.
- *Reset…*, on a trial copy's row and in its menu, and `reset <folder>`, put a trial copy back as the
  folder it was copied from (`IKE-Network/ike-issues#1491`). A new copy of that folder is made whole
  first. Then the trial copy as it is moves to the Trash, where it can be restored, and the new copy
  takes its name. Its small file says what the old one was for, with the date of the reset and who reset
  it; `by=assistant` names the assistant. Nothing is deleted, and the folder it was copied from is not
  changed.
- *Reset…* is shown only while the folder the small file names is still beside the copy. A folder that
  was marked as a trial copy later names no folder and cannot be reset. A reset is refused while a Komet
  has the copy, or the folder it was copied from, open.
- The question before a reset lists the work in the copy that is saved nowhere else. A change set that
  the folder it was copied from also has is not counted, because the new copy has it. `reset` refuses
  such work until `unsaved=trash` is added.

### Developer options and the UI driver

With Komet's UI driver a session presses a button in a running Komet and takes a picture of a window,
through a port that only programs on the same computer can reach (`IKE-Network/ike-issues#1429`).

- *Developer options*, a check box on the Komet tab, is a setting the dashboard keeps
  (`developerOptions`). With it on, an Open row offers *with the UI driver*.
- `open <folder> driver` does the same from the command line, whatever the setting.
- The dashboard asks the operating system for a free port and gives it to Komet as the system property
  `driver.port` on Komet's command line. The reply of `open` gives the port, and the Running list and
  `running` show it.
- A Komet that has no UI driver ignores the port. So `open` waits up to 30 seconds and says what it
  finds: that a UI driver answers on the port, that none answers, or that Komet ended first. The Running
  list and `running` say *no answer* beside a port that nothing answers on.
- The dashboard opens the port to see whether something answers, and sends nothing through it. A request
  from the dashboard or from a link reaches Komet through the request inbox, never through the driver.
- A Komet that is an application takes no option from the dashboard, so `driver` is refused for it.

### A Komet built on this computer

*Install from a folder…* on the Komet tab, and `komet-install-folder`, install a Komet that was built
on this computer: the folder of the Komet itself, with `bin/launchKomet`, or the working set that built
it, whose image is under `komet-desktop/target/jreleaser-jlink`. The dashboard copies it into the
install location, beside the Komets installed and never over one, as `komet-<version>`. Its version is
the one given with `version=`, else the time it was built, which JReleaser writes at the head of the
launcher. The folder it came from is left as it is, so a later build does not change the installed copy.

Such a Komet is listed as *built on this computer*, and it is never the latest Komet, however new its
version: a knowledge base opens in it only when it is set to it in the Open row, when it is opened from
that Komet on the Komet tab, or when a command names it with `komet=`. A Komet that was copied into the
install location by hand, whose `komet-app.properties` has a `source` that begins `file:`, is read the
same way.

## Authors

The dashboard starts Komet as the person who uses it. Until the registry of people runs, the person and
the assistant they direct are kept in a file of the dashboard's own, `~/.ike/authors.properties`
(`IKE-Network/ike-issues#1399`, steps 1 and 2). It is UTF-8, and the assistant may be left out. With
invented values:

```properties
person.name=Ada Lovelace
person.email=ada@komet.ike.network
person.earlier=ada@example.test, ada@engine.test
assistant.name=Ada's Claude
assistant.email=ada-claude@komet.ike.network
```

`person.earlier` may be left out too. It lists the addresses the person's work was committed under before
the person and the assistant each had an identity address. Nothing is committed under one. Komet reads the
line when it reads a document, and records that the person is responsible for the work committed under
each address.

Every Komet the dashboard starts is given git's `GIT_AUTHOR_NAME`, `GIT_AUTHOR_EMAIL`,
`GIT_COMMITTER_NAME` and `GIT_COMMITTER_EMAIL`, naming the person, so Komet's commits name the person
with no change to Komet. The dashboard's own commits, of a store's change sets and preferences, and the
Maven runs that make and connect knowledge-base projects name the person the same way. With no file
nothing is set, and git writes the name in its configuration, as before. A file that cannot be used is
named in the panel with the reason, and nothing is taken from it. The file is read at each launch and each
commit, so a change takes effect with no restart.

### Who Komet opens as

A knowledge base's Open row reads as one sentence: *Open* in a Komet *as* an author. The last part is a
choice of the two the file gives: the person with the assistant, and the person with no assistant. A
file that names no assistant gives the person's name alone, and with no file the row ends at the Komet.
The choice is kept for each folder, a new folder starts with the assistant, and a Komet's own Open row
shows the choice of the folder it opens.

What a launch sets for the choice:

- `GIT_AUTHOR_NAME`, `GIT_AUTHOR_EMAIL`, `GIT_COMMITTER_NAME` and `GIT_COMMITTER_EMAIL`, naming the person,
  for every Komet.
- `IKE_ASSISTANT=none`, when the folder opens with no assistant. Komet still reads the file of authors
  itself, and passes the assistant over: a narration and the assistant's own edits are then committed as
  the person. The tools Komet starts inherit the variable, and `DashboardCommand authors` reads it, so
  they see the same choice.
- `--user=<the person's name>`, with no password, so Komet's author screen opens with the person
  selected in a knowledge base that has them as a user. In a knowledge base that does not, the screen
  opens as it always has.

Komet takes the choice from version 26.1122.2027 on (`OpenAs.SINCE`, the first build after the Komet
change landed). An older Komet is started with git's variables alone, since `--user` would write a
warning in its log at each launch, and the panel says that it does not read a choice of no assistant.

`DashboardCommand authors` prints the two for other tools, each as git shows an author, then the earlier
addresses, and stops with a message when there is no file or it cannot be used:

```
person     Ada Lovelace <ada@komet.ike.network>
assistant  Ada's Claude <ada-claude@komet.ike.network>
earlier    ada@example.test
earlier    ada@engine.test
from       /Users/ada/.ike/authors.properties
```

With `IKE_ASSISTANT=none` in its environment the command prints no assistant.

A commit of the assistant's work, with the assistant as author and the person as committer, is written by
Komet, which reads the same file (step 3 of the issue).

## Remotes for a knowledge base's change sets and preferences

On the *Knowledge Bases* tab, a folder's detail lists the git repositories inside it under
*Repositories*: each one's branch, whether everything is committed, and whether it has a remote. The
change sets, which are shared with the others who author the knowledge base, are given a remote
there. *Add remote…* takes the address, *Check* shows what adding it will do, and the remote is added
only as it was checked. It is done with git alone:

1. A change-set folder that is no repository yet is made one, on the branch `main`.
2. Its remote, `origin`, is set.
3. It is pushed only when that adds to what the remote has. For an empty remote and a new repository a
   `README.md` is committed and pushed, as Komet does when it connects. When the remote already has
   other change sets, nothing is pushed and nothing is merged: Komet's sync pulls them and loads them.

Komet keeps its own record of the address and the login it syncs with, so its sync is still connected
in Komet, with the same address.

Your preferences for a knowledge base are given a remote of their own in the same place. They are
yours alone: your window layout, your journals, and your conversations with the assistant, which
contain whatever you typed. So use a private repository, where only you can read them. One private
repository can keep the preferences of all your knowledge bases: each is committed on a branch named
for its knowledge base. Sending them is your choice. When the remote is added, *Commit and push what
is there now* is ticked, and you can clear it to set the remote alone. Afterwards the folder's
*Repositories* offer *Commit and push* whenever there is something not yet sent. Nothing is sent by
itself. The dashboard does nothing while the knowledge base is open in Komet, which writes
preferences as it runs, and it never merges with what another machine pushed.

```bash
DashboardCommand changes-remote-check     solor-kb https://github.com/my-org/solor-changes.git
DashboardCommand changes-remote           solor-kb https://github.com/my-org/solor-changes.git
DashboardCommand preferences-remote-check solor-kb git@github.com:me/my-komet-preferences.git
DashboardCommand preferences-remote       solor-kb git@github.com:me/my-komet-preferences.git
DashboardCommand preferences-send         solor-kb
```

## New knowledge base

The *Projects* tab lists the projects that build knowledge bases. They are kept in
`~/knowledge-bases`, apart from the knowledge bases Komet opens, which are in `~/Solor`. Each project
shows the knowledge sources it is built from, where it deploys, the state of its git repository, and when it was
last built. *Build* runs `./mvnw verify` in it. *Deploy…* asks first, then runs `./mvnw deploy`.

A project with no remote offers *Add remote…*. Create the repository on your git host first, and
leave it empty. *Check* asks the remote what it has and shows what adding it will do. *Add remote and
push* then sets `origin`, has the POM's `<scm>` name the remote in place of the project's own folder,
commits that change alone, and pushes. This is the remote of the project that builds the knowledge
base, not of the knowledge base. A remote that cannot be read, or that already has other commits on
the branch, is refused before anything is changed.

A working set builds several projects together, in order: a knowledge base and the sources
it is assembled from, for example. *New working set…* makes an empty one, in a folder of its own in
`~/knowledge-bases` with its own git repository. A project joins a working set only once it builds
on its own: its page offers *Add to working set*, which moves its folder into the working set's
folder and has the working set list it as a member. *Remove from working set* moves it back out. The
list shows each working set with its members beneath it. A working set is built, not deployed; each
member is deployed from its own page.

*New knowledge base…*, on that tab, creates a Maven 4 project for a knowledge base built from
knowledge sources already on Nexus (IKE-Network/ike-issues#1370). The form asks for a name, the
knowledge sources in the order they are loaded, and a folder. *Choose knowledge sources…* lists every
protobuf on Nexus with a checkbox and, under its name, what it is: a single source or a whole
knowledge base, its coordinates, version, size and deploy date, and the release it was read from or
the knowledge bases it contains. Single sources and whole knowledge bases are listed apart, because
they cannot be combined yet. *Draft* shows what will be created, with each knowledge source at its
exact version on Nexus, and writes nothing. *Create knowledge base* then makes the project in a local
git repository with one commit and no remote, and the Projects tab shows it.

The work is done by two goals of `ike-maven-plugin`, `kb-create-draft` and `kb-create-publish`, run
by their full coordinates through a Maven wrapper the dashboard writes first, so no installed Maven is
needed. The build needs JDK 27 or later and git; the form says which is missing. The same steps run
from a shell:

```bash
DashboardCommand kb-draft my-kb knowledgeSources=network.ike.data:ncbi-gene-kb:zip:unreasoned-pb:20261020.1-SNAPSHOT
DashboardCommand kb-new   my-kb knowledgeSources=network.ike.data:ncbi-gene-kb:zip:unreasoned-pb:20261020.1-SNAPSHOT
DashboardCommand projects
DashboardCommand kb-remote-draft my-kb https://github.com/my-org/my-kb.git
DashboardCommand kb-remote       my-kb https://github.com/my-org/my-kb.git
DashboardCommand ws-new    my-ws
DashboardCommand ws-add    my-ws my-kb
DashboardCommand ws-remove my-ws my-kb
```

Each `property=value` is a property of the goals (`kind`, `collection`, `rocks`, and the others);
`folder=<path>` names the project's folder, `~/knowledge-bases/<name>` unless given. Projects are
kept apart from the knowledge bases in `~/Solor`. A name must be new: one that a project, a knowledge
base in `~/Solor` or a knowledge base on Nexus already has is refused, and a free one is offered. The dashboard
runs plugin version 284 to create a project, and 281 to add a remote. 284 is the first whose created
project names the repository its knowledge sources are read from (IKE-Network/ike-issues#1413): before
it, the project's build found them only where a person's Maven settings add that repository. The draft
says where they are read from, and names a mirror of those settings that would be read in its place. Set `IKE_DASHBOARD_TOOLING_VERSION` to run another for both, such as a snapshot under
test. Working sets are made and changed by `ike-workspace-maven-plugin` 227; `IKE_DASHBOARD_PLATFORM_VERSION`
names another.

## The application

```bash
./mvnw -Papp -pl ike-dashboard-app -am package -DskipTests
open "ike-dashboard-app/target/app/IKE Dashboard.app"
```

`-Papp` makes the application with jpackage, on a runtime jlinked from the dashboard's modules, its
version the build clock's (`ike:jpackage-props`), unsigned: `IKE Dashboard.app` on macOS, the folder
`IKE Dashboard` (with `IKE Dashboard.exe`) on Windows. Adding `-Psigned-app` on macOS signs it with the
Developer ID under the hardened runtime and notarizes and staples it (`ike:notarize`, ike-tooling 271 on);
that needs the signing identity and the `notarytool` keychain profile, which the installer build's agent
holds.

The window has the menu bar every IKE desktop application has, from the library
[ike-desktop](https://github.com/IKE-Network/ike-desktop): File, Edit, Window and Help, in the screen's menu
bar on macOS and at the top of the window on Windows and Linux. On macOS, About IKE Dashboard and Quit are in
the app menu, which the library reaches through JavaFX's glass classes; the macOS launcher gives it the two
flags for that (`src/main/jpackage/app-mac.args`, and for `javafx:run` the POM's `mac` profile). Without them
the dashboard still runs, with About in Help and Quit in File, and logs a warning. Windows and Linux get
neither flag: they have no app menu, and Java warns of a flag that names a package the platform has not got.

Help opens the dashboard's help book, *Using the IKE Dashboard*, in the person's browser, from a copy the
dashboard writes into its cache folder (`~/Library/Caches/IKE/IKE Dashboard/help/<version>` on macOS), so it
opens at once and with no network. The book is written in
[ike-user-guide](https://github.com/IKE-Network/ike-user-guide), never here: the build unpacks its one
page, `network.ike.guides:ike-dashboard:<version>:html` (`ike-user-guide.version` in the app's POM), into
the app's own classes, since a jar of no classes would be an automatic module, which jlink refuses.

The installer is made from that application after the build, into `ike-dashboard-app/target/installer`:

```bash
./mvnw -pl ike-dashboard-app -Papp exec:exec@jpackage-installer
```

On macOS it is a `.pkg` (signed with the Developer ID Installer under `-Psigned-app`, then notarized by
`ike:notarize@notarize-installer`), whose postinstall hands the application to the person who installed
it so it can update itself in place. On Windows it is a per-user `.msi` (WiX 3 on the `PATH`), with a
Start-menu entry and a shortcut. An MSI's version allows at most 255.255.65535, so the `.msi` takes
`dashboard.msi.version`; the Windows installer build names both versions (see [Releases](#releases)).

The icon is the IKE pill of the brand guide (`brand-logo-powered-by` in `ike-lab-documents`) on a
Midnight tile: an `.icns` for the macOS application, an `.ico` for the Windows launcher and `.msi`, a
`.png` for Linux, and the window's own icon. The `.pkg` shows the pill in place of jpackage's Duke, and
the application's `Info.plist` (`src/main/jpackage-resources/mac`) names the macOS its runtime is
built for, 11.0. The SVGs in `ike-dashboard-app/src/main/icons` are the source; after changing one,
run `render-icons.sh` there on macOS and commit what it writes.

## Self-update

The dashboard updates itself in plain Java (decision 2 of `dev-ike-dashboard`), with the code that
installs Komet versions. When it runs as the application, it asks Nexus, on start and every hour, for
the newest `ike-dashboard-app` with a zip for this machine, as it asks for `komet-app`. A newer one
than the one running is a Notices card, *IKE Dashboard <version> is available*, whose one action,
*Update and restart*, on macOS:

1. downloads the zip through the local Maven repository, as a transfer that can be cancelled and
   resumed, and checks it against the `.sha1` Nexus keeps beside it;
2. unpacks it with `ditto` beside the application, in `.ike-dashboard-update/new`, and refuses it unless
   it is the dashboard (`network.ike.dashboard`) of that version, `codesign --verify --deep --strict`
   accepts it, and `spctl --assess` (Gatekeeper) would open it. A file Java downloads carries no
   quarantine, so Gatekeeper never assesses it unless asked;
3. starts a helper (`.ike-dashboard-update/swap.sh`, logging to
   `~/Library/Logs/IKE Dashboard/self-update.log`) and quits. The helper waits for the dashboard to exit,
   moves the old application to `.ike-dashboard-update/previous`, moves the new one in, and opens it.
   If the new one cannot be moved in, the old one is put back.

The new dashboard removes `.ike-dashboard-update` once it has started, so the previous application is
kept until then: if an update does not start, move `.ike-dashboard-update/previous/IKE Dashboard.app`
back. Running Komets are independent processes and are not affected.

Where the dashboard runs decides where the update goes:

- in place, when the folder it is in can be written;
- into `~/Applications`, when it cannot, such as an administrator's `/Applications` or a disk image.
  The card says so, and the old copy stays where it was;
- nowhere yet, when macOS runs it *translocated*: opened where it was downloaded, from a randomized
  read-only copy. The card is then *Move the IKE Dashboard into your Applications folder*; its action
  copies the running application into `~/Applications`, checks it as it checks a download, removes its
  quarantine so macOS opens it in place, and restarts it there. If a dashboard as new is already
  there, it opens that one instead.

On Windows the steps are the same, without a signature: the dashboard is not signed yet (KEC,
2026-10-26), so the `.sha1` is the check. Java unpacks the zip, which must hold the dashboard
(`app\IKE Dashboard.cfg` runs `network.ike.dashboard.app`) of that version; the helper is
`.ike-dashboard-update\swap.ps1`, run by PowerShell, logging to
`%LOCALAPPDATA%\IKE Dashboard\logs\self-update.log`, and it starts the new `IKE Dashboard.exe`. The
`.msi` installs into `%LOCALAPPDATA%\IKE Dashboard`, which the person can write, so the update goes in
place; one that cannot be written goes into `%LOCALAPPDATA%\Programs\IKE Dashboard`. Nothing is
translocated.

A dashboard run from a build (`javafx:run`, or `DashboardCommand` on a JDK) is not an application and
offers no update. From a shell, `DashboardCommand self-update "<path>/IKE Dashboard.app"` does steps
1–3 for a named application, with the helper waiting for the command to end.

## Releases

The dashboard comes as Komet does (KEC, 2026-10-26): an installer for people on each platform, and a
zipped application on Nexus for the self-update. TeamCity's **Publish to GitHub** (IKE Dashboard
project, run by hand) runs:

- **Installer macOS**, which signs the application with the Developer ID, notarizes and staples it, and
  deploys it to Nexus `ike-public` as `network.ike.dashboard:ike-dashboard-app:<version>:zip:osx-aarch64`;
  then makes the `.pkg` from it, signed, notarized and stapled. Its build number is the version.
- **Installer Windows**, on the Windows agent, which runs every test there, makes the application under
  the macOS build's version, deploys it as `…:zip:windows-x86_64`, and makes the `.msi` from it. The
  `.msi`'s own version is `yy.M.<minute of the month>`, which an MSI allows and which still sorts.

It then publishes both installers as release `v<version>`, under the version-free names
`IKE-Dashboard-osx-aarch64.pkg` and `IKE-Dashboard-windows-x86_64.msi`, each with its `.sha256`, and
marks it Latest, which is what keeps the download links stable. Older versions stay on the releases page
and on Nexus. The release notes name the JDK and JavaFX builds the installers bundle, as each installer
build read them from the application it made.

## Build

```bash
./mvnw clean verify
```

Java 27 with preview features, as Komet's working set. Maven must run on JDK 27.0.1.1 or later, and the
build stops on an older JDK 27: the application's runtime is linked from the JDK that runs Maven, and
27.0.1.1 carries the security fixes of November 2026. Builds are at https://jdk.java.net/27/.
