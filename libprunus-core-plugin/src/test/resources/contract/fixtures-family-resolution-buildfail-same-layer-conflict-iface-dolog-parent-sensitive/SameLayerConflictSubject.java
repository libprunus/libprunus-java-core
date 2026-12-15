package contract;

public class SameLayerConflictSubject extends SameLayerConflictSensitiveParent
        implements SameLayerConflictDoLogInterface {

    @Override
    public String ifaceMarker() {
        return "iface";
    }

    @Override
    public String commonOp() {
        return "subject-op";
    }

    public String process(String x) {
        return x;
    }
}
