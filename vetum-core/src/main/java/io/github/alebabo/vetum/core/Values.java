package io.github.alebabo.vetum.core;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * Value comparison and rendering that treats {@code 10.0} and {@code 10.00} as equal,
 * so changesets and hashes don't depend on numeric scale.
 */
public final class Values {

    private Values() {
    }

    public static boolean same(Object a, Object b) {
        if (a instanceof Number x && b instanceof Number y) {
            return toDecimal(x).compareTo(toDecimal(y)) == 0;
        }
        return Objects.equals(a, b);
    }

    public static String render(Object value) {
        if (value == null) {
            return "null";
        }
        if (value instanceof Number number) {
            return toDecimal(number).stripTrailingZeros().toPlainString();
        }
        return value.toString();
    }

    private static BigDecimal toDecimal(Number number) {
        return number instanceof BigDecimal decimal ? decimal : new BigDecimal(number.toString());
    }
}
