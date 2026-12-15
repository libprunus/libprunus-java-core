package contract;

import org.libprunus.core.log.annotation.Sensitive;

@Sensitive
public class SameLayerConflictSensitiveParent {
    public String parentMarker() {
        return "parent";
    }

    public String commonOp() {
        return "parent-op";
    }
}
