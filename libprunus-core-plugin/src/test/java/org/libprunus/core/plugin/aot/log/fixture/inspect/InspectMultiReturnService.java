package org.libprunus.core.plugin.aot.log.fixture.inspect;

import java.util.List;
import org.libprunus.core.log.annotation.DoNotLog;
import org.libprunus.core.log.annotation.Sensitive;

public class InspectMultiReturnService {

    public String classify(@Sensitive String input) {
        if (input == null) return "null";
        if (input.isEmpty()) return "empty";
        if (input.length() < 4) return "short";
        return "long";
    }

    public int firstIndex(List<String> items, @DoNotLog String target) {
        if (items == null || target == null) return -1;
        for (int i = 0; i < items.size(); i++) {
            if (target.equals(items.get(i))) return i;
        }
        return -1;
    }

    public int multiply(int a, int b) {
        if (a == 0 || b == 0) return 0;
        return a * b;
    }

    @Sensitive
    public void record(String key, String value) {
        // no-op
    }

    /** Instrumentation must shift the wide accumulator and the loop counter together. */
    public long accumulate(long base, int steps) {
        long result = base;
        for (int i = 1; i <= steps; i++) {
            if (i % 2 == 0) {
                result += i;
            } else {
                result -= 1;
            }
        }
        return result;
    }

    public double weighted(int base, int steps) {
        double acc = 0.0;
        for (int i = 1; i <= steps; i++) {
            if (i % 2 == 0) {
                acc += (double) base * i;
            } else {
                acc -= base;
            }
        }
        return acc;
    }

    public float average(int total, int count) {
        float acc = total;
        for (int i = 0; i < count; i++) {
            if (i % 2 == 0) {
                acc += 0.5f;
            } else {
                acc -= 1.5f;
            }
        }
        return acc;
    }

    public String join(String sep, int count) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < count; i++) {
            if (i > 0) sb.append(sep);
            sb.append(i);
        }
        return sb.toString();
    }

    /** Exercises local slot shifts across all load, store and increment categories. */
    public String complex(long limit, double scale, List<String> items) {
        int count = 0;
        long total = 0L;
        double dsum = 0.0;
        float fsum = 0.0f;
        StringBuilder buf = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            String s = items.get(i);
            if (s == null || s.isEmpty()) {
                count--;
                continue;
            }
            count++;
            total += s.length();
            dsum += scale;
            fsum += 1.0f;
            buf.append(s.charAt(0));
            if (total >= limit) {
                count += 100;
                break;
            }
        }
        return count + ":" + total + ":" + (long) dsum + ":" + (int) fsum + ":" + buf;
    }
}
