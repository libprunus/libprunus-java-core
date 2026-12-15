package org.libprunus.json;

final class JsonNumberSpelling {

    private JsonNumberSpelling() {}

    static boolean valid(String literal) {
        int length = literal.length();
        if (length == 0) {
            return false;
        }
        int index = literal.charAt(0) == '-' ? 1 : 0;
        if (index == length || !digit(literal.charAt(index))) {
            return false;
        }
        index = literal.charAt(index) == '0' ? index + 1 : afterDigits(literal, index + 1);
        if (index < length && literal.charAt(index) == '.') {
            int start = index + 1;
            index = afterDigits(literal, start);
            if (index == start) {
                return false;
            }
        }
        if (index < length && (literal.charAt(index) == 'e' || literal.charAt(index) == 'E')) {
            int start = index + 1;
            if (start < length && (literal.charAt(start) == '+' || literal.charAt(start) == '-')) {
                start++;
            }
            index = afterDigits(literal, start);
            if (index == start) {
                return false;
            }
        }
        return index == length;
    }

    static boolean digit(char character) {
        return character >= '0' && character <= '9';
    }

    private static int afterDigits(String literal, int index) {
        while (index < literal.length() && digit(literal.charAt(index))) {
            index++;
        }
        return index;
    }
}
