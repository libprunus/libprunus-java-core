package contract;

import org.libprunus.core.log.annotation.DoNotLog;

@DoNotLog
public class SameLayerConflictDoNotLogParent {
    public String parentMarker() {
        return "parent";
    }

    public String commonOp() {
        return "parent-op";
    }
}
