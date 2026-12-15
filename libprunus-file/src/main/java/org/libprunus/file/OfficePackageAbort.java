package org.libprunus.file;

import static org.libprunus.file.FileInspectionRefusalLog.Stage.*;

import org.jspecify.annotations.Nullable;
import org.libprunus.file.FileInspectionRefusalLog.Rule;
import org.libprunus.file.FileInspectionRefusalLog.Stage;

abstract sealed class OfficePackageAbort extends RuntimeException
        permits OfficePackageAbort.Refused, OfficePackageAbort.Cancelled {
    static final Check FORMAT = new Check(OfficePackageRefusal.FORMAT, Rule.FORMAT, PACKAGE);
    static final Check ENCRYPTED = new Check(OfficePackageRefusal.ENCRYPTED, Rule.ENCRYPTED, PACKAGE);
    static final Check MEMBERS = new Check(OfficePackageRefusal.MEMBERS, Rule.MEMBERS, PACKAGE);
    static final Check AMBIGUOUS_MEMBER =
            new Check(OfficePackageRefusal.AMBIGUOUS_MEMBER, Rule.AMBIGUOUS_MEMBER, PACKAGE);
    static final Check INCONSISTENT_ENTRY =
            new Check(OfficePackageRefusal.INCONSISTENT_ENTRY, Rule.INCONSISTENT_ENTRY, PACKAGE);

    private static final @Nullable Throwable NO_CAUSE = null;
    private static final boolean ENABLE_SUPPRESSION = false;
    private static final boolean WRITABLE_STACK_TRACE = false;

    private OfficePackageAbort() {
        super("Office package inspection stopped", NO_CAUSE, ENABLE_SUPPRESSION, WRITABLE_STACK_TRACE);
    }

    abstract OfficePackageInspection result();

    abstract void logRefusal();

    static Refused refused(Check check) {
        return refused(check.reason(), check.rule(), check.stage());
    }

    static Refused refused(OfficePackageRefusal reason, Rule rule, Stage stage) {
        return new Refused(reason, rule, stage);
    }

    static void require(boolean condition, Check check) {
        if (!condition) throw refused(check);
    }

    record Check(OfficePackageRefusal reason, Rule rule, Stage stage) {}

    static final class Refused extends OfficePackageAbort {
        private final OfficePackageRefusal reason;
        private final Rule rule;
        private final Stage stage;

        private Refused(OfficePackageRefusal reason, Rule rule, Stage stage) {
            this.reason = reason;
            this.rule = rule;
            this.stage = stage;
        }

        @Override
        OfficePackageInspection.Rejected result() {
            return new OfficePackageInspection.Rejected(reason);
        }

        @Override
        void logRefusal() {
            FileInspectionRefusalLog.log(rule, stage);
        }
    }

    static final class Cancelled extends OfficePackageAbort {
        @Override
        OfficePackageInspection.Cancelled result() {
            return new OfficePackageInspection.Cancelled();
        }

        @Override
        void logRefusal() {
            FileInspectionRefusalLog.log(Rule.CANCELLATION, REQUEST);
        }
    }
}
