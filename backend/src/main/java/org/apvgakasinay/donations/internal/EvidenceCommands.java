package org.apvgakasinay.donations.internal;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.PrintStream;
import java.util.Set;
import org.apvgakasinay.identity.OperatorCommandSet;
import org.springframework.stereotype.Component;

/**
 * The operator's way to let one run of the evidence sweep pass when the daily task refuses:
 *
 *   java -jar apv-backend.jar operator evidence-sweep
 *
 * Run on the server, on the terminal, never over the network. It shows what the sweep sees and
 * why it refuses, and goes on only when the operator types the number of files that will be
 * held. Those files are moved to the holding area, not deleted, exactly as by the daily task.
 */
@Component
public class EvidenceCommands implements OperatorCommandSet {

    private static final Set<String> COMMANDS = Set.of("evidence-sweep");

    private final EvidenceSweep sweep;
    private final DonationSettings settings;

    public EvidenceCommands(EvidenceSweep sweep, DonationSettings settings) {
        this.sweep = sweep;
        this.settings = settings;
    }

    @Override
    public Set<String> commands() {
        return COMMANDS;
    }

    @Override
    public int run(String command, String operator, BufferedReader in, PrintStream out) throws IOException {
        if (settings.evidenceRoot() == null) {
            out.println("Refused: no evidence directory is configured (APV_EVIDENCE_ROOT).");
            return 1;
        }
        EvidenceSweep.Preview seen = sweep.preview();
        out.println("Stored screenshot files in the evidence directory: " + seen.stored());
        out.println("Screenshot rows in this database: " + seen.rows());
        out.println("Files more than an hour old that this database does not know: " + seen.unknown());
        out.println("Files in the holding area: " + seen.holding());
        out.println("Entries the storage service did not write (never touched): " + seen.foreign());
        if (seen.refusal() == null) {
            out.println("The daily task would not refuse this. Running it now.");
            print(sweep.run(), out);
            return 0;
        }
        if (seen.refusal() == EvidenceSweep.Refusal.HOLDING_AREA_UNSAFE) {
            out.println("The daily task refuses: " + seen.problem() + ".");
            out.println("Nothing can be held until the holding area is a real directory: a file is never moved through a link. "
                    + "Replace it with a directory, and move back what it pointed at if anything was held there. Nothing was changed.");
            return 1;
        }
        out.println(seen.refusal() == EvidenceSweep.Refusal.NO_ROWS
                ? "The daily task refuses: this database has no screenshot row at all."
                : "The daily task refuses: " + seen.unknown() + " is more than the bound of " + seen.bound() + ".");
        out.println("Check first that this is the right database for this directory. If the files were restored before their rows, restore the rows.");
        out.println("Going on moves those " + seen.unknown() + " files to the holding area. They are deleted after " + settings.sweepHoldDays()
                + " days there, and can be put back until then.");
        out.print("Type the number of files to hold to go on, anything else to stop: ");
        out.flush();
        String typed = in.readLine();
        if (typed == null || !typed.strip().equals(String.valueOf(seen.unknown()))) {
            out.println("Stopped. Nothing was changed.");
            return 1;
        }
        EvidenceSweep.Result result = sweep.runAccepting(seen.unknown(), operator);
        if (result.refusal() != null) {
            out.println("Refused: the directory changed meanwhile, so the number no longer matches. Nothing was held. Run the command again.");
            return 1;
        }
        print(result, out);
        return 0;
    }

    private static void print(EvidenceSweep.Result result, PrintStream out) {
        out.println("Held: " + result.held() + ". Deleted: " + (result.deletedMarked() + result.deletedPartial() + result.expired())
                + ". Put back: " + result.putBack() + ". In the holding area now: " + result.holding() + ".");
    }
}
