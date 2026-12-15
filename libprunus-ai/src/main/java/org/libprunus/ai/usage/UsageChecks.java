package org.libprunus.ai.usage;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;

final class UsageChecks {

    private final List<UsageCheck> checks = new ArrayList<>();

    void add(UsageCheck check) {
        for (int index = 0; index < checks.size(); index++) {
            UsageCheck previous = checks.get(index);
            int order = check.issue().compareTo(previous.issue());
            if (order == 0) {
                EnumSet<Dimension> affected = EnumSet.copyOf(previous.affected());
                affected.addAll(check.affected());
                checks.set(index, new UsageCheck(check.issue(), affected));
                return;
            }
            if (order < 0) {
                checks.add(index, check);
                return;
            }
        }
        checks.add(check);
    }

    List<UsageCheck> freeze() {
        return checks.isEmpty() ? List.of() : Collections.unmodifiableList(checks);
    }
}
