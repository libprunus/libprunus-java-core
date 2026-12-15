package org.libprunus.ai.outcome;

public sealed interface ReportedUrl permits ReportedUrl.Absent, ReportedUrl.Null, ReportedUrl.Value {

    record Absent() implements ReportedUrl {}

    record Null() implements ReportedUrl {}

    record Value(String text) implements ReportedUrl {
        public Value {
            ReportedText.require(text, "reported url");
        }
    }
}
