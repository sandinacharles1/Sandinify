package com.example.sandinify.playlists.service;

import java.math.BigInteger;
import java.util.List;

final class PlaylistOrder {

    static final int KEY_WIDTH = 38;
    private static final BigInteger MAX = BigInteger.TEN.pow(KEY_WIDTH).subtract(BigInteger.ONE);

    private PlaylistOrder() {}

    static String between(String lower, String upper) {
        BigInteger low = lower == null ? BigInteger.ZERO : new BigInteger(lower);
        BigInteger high = upper == null ? MAX : new BigInteger(upper);
        if (high.subtract(low).compareTo(BigInteger.ONE) <= 0) {
            return null;
        }
        return format(low.add(high).divide(BigInteger.TWO));
    }

    static String at(int index, int size) {
        BigInteger spacing = MAX.divide(BigInteger.valueOf((long) size + 1));
        return format(spacing.multiply(BigInteger.valueOf((long) index + 1)));
    }

    private static String format(BigInteger value) {
        String digits = value.toString();
        return "0".repeat(KEY_WIDTH - digits.length()) + digits;
    }
}
