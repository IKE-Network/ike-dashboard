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
import java.io.PrintStream;

/**
 * The dashboard's second program, {@code ike-dashboard}, beside the one that opens the window (KEC,
 * 2026-12-03, decision 25 of the {@code dev-ike-dashboard} topic; IKE-Network/ike-issues#1422): it runs
 * the commands of {@link DashboardCommand} from the installed application, where until now they ran only
 * from the source folder with a JDK.
 *
 * <p>A script reads the status a program ends with, and a person reads one line, so a command that is
 * refused or not understood ends with status 1 and its reason alone, with no stack trace. A failure
 * nobody foresaw ends with status 2 and the trace, which says where it failed.
 */
public final class DashboardCommandLine {

    /** The status of a command that was refused, or was not written as it must be. */
    static final int REFUSED = 1;

    /** The status of a command that failed in a way nobody foresaw. */
    static final int FAILED = 2;

    private DashboardCommandLine() {
    }

    /**
     * Runs one command and ends with its status.
     *
     * @param args the command and its words
     */
    public static void main(String[] args) {
        // A command's lines go to the dashboard's log, with the window's (IKE-Network/ike-issues#1438).
        DashboardLog.start(DashboardSettings.current().logFolder(), DashboardLog.COMMAND);
        int status = run(args, System.err);
        if (status != 0) {
            System.exit(status);
        }
    }

    /**
     * Runs one command.
     *
     * @param args the command and its words
     * @param err  where the reason for a refusal or a failure is written
     * @return 0 when the command did what it was asked, {@value #REFUSED} when it was refused or not
     *         understood, {@value #FAILED} when it failed
     */
    static int run(String[] args, PrintStream err) {
        String command = args.length == 0 ? "list" : String.join(" ", args);
        DashboardLog.info("Command: " + command);
        try {
            DashboardCommand.main(args);
            DashboardLog.info("Done: " + command);
            return 0;
        } catch (IllegalArgumentException | IllegalStateException | IOException e) {
            String reason = e.getMessage() == null ? e.toString() : e.getMessage();
            DashboardLog.warn("Refused: " + command + "\n" + reason);
            err.println(reason);
            return REFUSED;
        } catch (Exception e) {
            DashboardLog.error("Failed: " + command, e);
            e.printStackTrace(err);
            return FAILED;
        }
    }
}
