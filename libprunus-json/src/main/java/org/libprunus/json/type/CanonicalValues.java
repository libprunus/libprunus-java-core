package org.libprunus.json.type;

import java.util.HashMap;
import java.util.List;
import org.libprunus.core.bytes.Bytes;
import org.libprunus.json.JsonArray;
import org.libprunus.json.JsonBoolean;
import org.libprunus.json.JsonLimits;
import org.libprunus.json.JsonNull;
import org.libprunus.json.JsonNumber;
import org.libprunus.json.JsonObject;
import org.libprunus.json.JsonOutput;
import org.libprunus.json.JsonString;
import org.libprunus.json.JsonTreeGate;
import org.libprunus.json.JsonTreeResult;
import org.libprunus.json.JsonValue;
import org.libprunus.json.JsonWriteResult;
import org.libprunus.json.JsonWriter;
import org.libprunus.json.Sha256Sink;
import org.libprunus.json.type.TypePlan.Budget;
import org.libprunus.json.type.TypePlan.BudgetRefused;
import org.libprunus.json.type.TypePlan.CanonicalBytes;
import org.libprunus.json.type.TypePlan.CanonicalValueWriting;
import org.libprunus.json.type.TypePlan.CanonicalWriting;
import org.libprunus.json.type.TypePlan.ContentDigest;
import org.libprunus.json.type.TypePlan.ContentHash;
import org.libprunus.json.type.TypePlan.Rule;
import org.libprunus.json.type.TypePlan.TypedValue;
import org.libprunus.json.type.TypePlan.Written;

final class CanonicalValues {
    private CanonicalValues() {}

    static ContentHash digest(Bytes bytes) {
        try {
            var digest = java.security.MessageDigest.getInstance("SHA-256");
            digest.update(bytes.asReadOnlyBuffer());
            return ContentHash.of(Bytes.copyOf(digest.digest()));
        } catch (java.security.NoSuchAlgorithmException failure) {
            throw new IllegalStateException(failure);
        }
    }

    static CanonicalValueWriting write(JsonValue value, Budget budget, JsonOutput output) {
        output.limitTo(budget.bytes());
        return switch (JsonWriter.exact(value, budget.json().maxWrittenCodePoints(), output)) {
            case JsonWriteResult.Rejected rejected ->
                new BudgetRefused(
                        switch (rejected.kind()) {
                            case TEXT_LENGTH -> Rule.WRITTEN;
                            case BYTE_LIMIT -> Rule.BYTES;
                            case NUMBER_OUT_OF_RANGE -> Rule.RANGE;
                        });
            case JsonWriteResult.Written written ->
                new CanonicalBytes(written.utf8(), output.finishDigest().map(ContentHash::of));
            case JsonWriteResult.Digested ignored ->
                new ContentDigest(ContentHash.of(output.finishDigest().orElseThrow()));
        };
    }

    static CanonicalWriting definition(TypePlan plan, TypedValue typed) {
        var written = plan.write(
                typed,
                JsonOutput.bytesAndDigest(Sha256Sink.open(), plan.budget().bytes()));
        return switch (written) {
            case BudgetRefused refused -> refused;
            case CanonicalBytes bytes ->
                new Written(bytes.bytes(), bytes.identity().orElseThrow());
            case ContentDigest ignored -> throw new IllegalStateException("Missing canonical bytes");
        };
    }

    static long size(JsonValue value) {
        var result = JsonTreeGate.exact(value, new JsonLimits(Integer.MAX_VALUE), List.of());
        return result instanceof JsonTreeResult.Accepted accepted
                ? accepted.proof().measures().bytes()
                : Long.MAX_VALUE;
    }

    static Object instance(JsonValue value) {
        return switch (value) {
            case JsonNumber number -> decimalKey(number.literal());
            case JsonObject object -> {
                var members = new HashMap<String, Object>();
                for (var member : object.members()) members.put(member.name(), instance(member.value()));
                yield members;
            }
            case JsonArray array ->
                array.elements().stream().map(CanonicalValues::instance).toList();
            case JsonBoolean ignored -> value;
            case JsonNull ignored -> value;
            case JsonString ignored -> value;
        };
    }

    private record NumberKey(String digits, java.math.BigInteger exponent) {}

    private static NumberKey decimalKey(String literal) {
        int exponentAt = Math.max(literal.indexOf('e'), literal.indexOf('E'));
        String coefficient = exponentAt < 0 ? literal : literal.substring(0, exponentAt);
        String digits = coefficient.replace(".", "");
        int point = coefficient.indexOf('.');
        int scale = point < 0 ? 0 : coefficient.length() - point - 1;
        int first = digits.charAt(0) == '-' ? 1 : 0;
        while (first < digits.length() && digits.charAt(first) == '0') first++;
        if (first == digits.length()) return new NumberKey("0", java.math.BigInteger.ZERO);
        int end = digits.length();
        while (digits.charAt(end - 1) == '0') end--;
        var exponent = exponentAt < 0
                ? java.math.BigInteger.ZERO
                : new java.math.BigInteger(literal.substring(exponentAt + 1));
        return new NumberKey(
                (literal.charAt(0) == '-' ? "-" : "") + digits.substring(first, end),
                exponent.add(java.math.BigInteger.valueOf((long) digits.length() - end - scale)));
    }
}
