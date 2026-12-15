package org.libprunus.json;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.libprunus.json.JsonRefusal.Operation;
import org.libprunus.json.JsonTreeResult.Kind;

final class TreeCheck {

    private enum CharacterCheck {
        REQUIRED,
        PROVEN
    }

    private final JsonLimits limits;
    private final JsonIJsonProof.Rule rule;
    private int depth;
    private long members;
    private long items;
    private long extraBytes;
    private final WrittenBudget budget;
    private final @Nullable IdentityHashMap<JsonValue, JsonIJsonProof> proofs;
    private final DuplicateNames duplicateNames = new DuplicateNames();
    private final ArrayList<Frame> frames = new ArrayList<>();

    private TreeCheck(JsonLimits limits, List<JsonIJsonProof> reusableProofs, JsonIJsonProof.Rule rule) {
        this.rule = rule;
        this.limits = limits;
        budget = new WrittenBudget(limits.maxWrittenCodePoints());
        if (reusableProofs.isEmpty()) {
            proofs = null;
        } else {
            IdentityHashMap<JsonValue, JsonIJsonProof> byRoot = new IdentityHashMap<>(reusableProofs.size());
            for (JsonIJsonProof proof : reusableProofs) {
                if (proof.covers(limits, rule)) byRoot.put(proof.root(), proof);
            }
            proofs = byRoot;
        }
    }

    static JsonTreeResult check(JsonValue root, JsonLimits limits, List<JsonIJsonProof> reusableProofs) {
        return check(root, limits, reusableProofs, JsonIJsonProof.Rule.BINARY64_V1);
    }

    static JsonTreeResult check(
            JsonValue root, JsonLimits limits, List<JsonIJsonProof> proofs, JsonIJsonProof.Rule rule) {
        for (var proof : proofs)
            if (proof.root() == root && proof.covers(limits, rule)) return new JsonTreeResult.Accepted(proof);
        return new TreeCheck(limits, proofs, rule).walk(root);
    }

    private JsonTreeResult walk(JsonValue root) {
        Kind failure = visit(root, CharacterCheck.REQUIRED);
        while (failure == null && !frames.isEmpty()) {
            Frame frame = frames.getLast();
            if (frame.nextIndex == frame.size) {
                failure = charge(JsonSpelling.forToken(frame.endToken));
                if (failure == null) {
                    frames.removeLast();
                    duplicateNames.containerBoundary(frame.endToken, frame.characterCheck == CharacterCheck.REQUIRED);
                }
            } else {
                failure = child(frame);
            }
        }
        if (failure == null) {
            long written = limits.maxWrittenCodePoints() - budget.remaining();
            var measures = new JsonIJsonProof.Measurements(written, extraBytes + written, depth, members, items);
            return new JsonTreeResult.Accepted(new JsonIJsonProof(root, rule, measures));
        }
        JsonRefusal.log(failure.rule(), Operation.TREE_CHECK);
        List<Integer> slots = failure == Kind.TEXT_LENGTH ? List.of() : snapshot();
        duplicateNames.clear();
        return new JsonTreeResult.Rejected(failure, new JsonTreePosition(slots));
    }

    private @Nullable Kind child(Frame frame) {
        int slot = frame.nextIndex++;
        CharacterCheck characterCheck = frame.characterCheck;
        if (slot > 0 && !budget.take(JsonSpelling.COMMA.width())) {
            return Kind.TEXT_LENGTH;
        }
        return switch (frame) {
            case ObjectFrame object -> {
                members++;
                JsonMember member = object.object.members().get(slot);
                Kind failure = quoted(member.name(), characterCheck);
                if (failure != null) {
                    yield failure;
                }
                if (characterCheck == CharacterCheck.REQUIRED && !duplicateNames.add(member.name())) {
                    yield Kind.DUPLICATE_MEMBER;
                }
                if (!budget.take(JsonSpelling.COLON.width())) {
                    yield Kind.TEXT_LENGTH;
                }
                yield visit(member.value(), characterCheck);
            }
            case ArrayFrame array -> visit(array.array.elements().get(slot), characterCheck);
        };
    }

    private @Nullable Kind visit(JsonValue value, CharacterCheck inherited) {
        CharacterCheck characterCheck =
                inherited == CharacterCheck.PROVEN || proofs != null && proofs.containsKey(value)
                        ? CharacterCheck.PROVEN
                        : CharacterCheck.REQUIRED;
        items++;
        return switch (value) {
            case JsonObject object -> {
                Kind failure = admitContainer(JsonToken.START_OBJECT, characterCheck);
                if (failure == null) {
                    frames.add(new ObjectFrame(object, characterCheck));
                }
                yield failure;
            }
            case JsonArray array -> {
                Kind failure = admitContainer(JsonToken.START_ARRAY, characterCheck);
                if (failure == null) {
                    frames.add(new ArrayFrame(array, characterCheck));
                }
                yield failure;
            }
            case JsonString string -> quoted(string.value(), characterCheck);
            case JsonNumber number -> chargeNumber(number);
            case JsonBoolean bool ->
                switch (bool) {
                    case TRUE -> charge(JsonSpelling.TRUE);
                    case FALSE -> charge(JsonSpelling.FALSE);
                };
            case JsonNull ignored -> charge(JsonSpelling.NULL);
        };
    }

    private @Nullable Kind chargeNumber(JsonNumber number) {
        String spelling =
                rule == JsonIJsonProof.Rule.EXACT_V1 ? number.literal() : CanonicalNumber.render(number.literal());
        if (spelling == null) {
            return Kind.NUMBER_OUT_OF_RANGE;
        }
        return budget.take(JsonSpelling.asciiWidth(spelling)) ? null : Kind.TEXT_LENGTH;
    }

    private @Nullable Kind admitContainer(JsonToken opener, CharacterCheck characterCheck) {
        Kind failure = charge(JsonSpelling.forToken(opener));
        if (failure != null) {
            return failure;
        }
        if (!limits.permitsContainerAtDepth(frames.size())) {
            return Kind.NESTING_DEPTH;
        }
        depth = Math.max(depth, frames.size() + 1);
        duplicateNames.containerBoundary(opener, characterCheck == CharacterCheck.REQUIRED);
        return null;
    }

    private @Nullable Kind quoted(String text, CharacterCheck characterCheck) {
        if (!budget.take(JsonSpelling.QUOTE.width())) {
            return Kind.TEXT_LENGTH;
        }
        for (int index = 0; index < text.length(); ) {
            if (!budget.permits(1)) {
                return Kind.TEXT_LENGTH;
            }
            int codePoint = text.codePointAt(index);
            if (characterCheck == CharacterCheck.REQUIRED) {
                JsonUnicode.Fault fault = JsonUnicode.fault(codePoint);
                if (fault != null) {
                    return switch (fault) {
                        case UNPAIRED_SURROGATE -> Kind.UNPAIRED_SURROGATE;
                        case NONCHARACTER -> Kind.NONCHARACTER;
                    };
                }
            }
            if (!budget.take(JsonEscape.forCodePoint(codePoint).writtenCodePoints())) {
                return Kind.TEXT_LENGTH;
            }
            extraBytes += codePoint < 128 ? 0 : codePoint < 2048 ? 1 : codePoint < 65536 ? 2 : 3;
            index += Character.charCount(codePoint);
        }
        return charge(JsonSpelling.QUOTE);
    }

    private @Nullable Kind charge(JsonSpelling spelling) {
        return budget.take(spelling.width()) ? null : Kind.TEXT_LENGTH;
    }

    private List<Integer> snapshot() {
        List<Integer> slots = new ArrayList<>(frames.size());
        for (Frame frame : frames) {
            slots.add(frame.nextIndex - 1);
        }
        return slots;
    }

    private abstract static sealed class Frame permits ObjectFrame, ArrayFrame {

        private final int size;
        private final JsonToken endToken;
        private final CharacterCheck characterCheck;
        private int nextIndex;

        private Frame(int size, JsonToken endToken, CharacterCheck characterCheck) {
            this.size = size;
            this.endToken = endToken;
            this.characterCheck = characterCheck;
        }
    }

    private static final class ObjectFrame extends Frame {

        private final JsonObject object;

        private ObjectFrame(JsonObject object, CharacterCheck characterCheck) {
            super(object.members().size(), JsonToken.END_OBJECT, characterCheck);
            this.object = object;
        }
    }

    private static final class ArrayFrame extends Frame {

        private final JsonArray array;

        private ArrayFrame(JsonArray array, CharacterCheck characterCheck) {
            super(array.elements().size(), JsonToken.END_ARRAY, characterCheck);
            this.array = array;
        }
    }
}
