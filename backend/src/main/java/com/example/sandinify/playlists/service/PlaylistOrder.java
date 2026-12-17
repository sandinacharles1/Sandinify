package com.example.sandinify.playlists.service;

import java.math.BigInteger;

final class PlaylistOrder {

    static final int MAX_KEY_LENGTH = 255;
    private static final BigInteger BASE = BigInteger.valueOf(26);

    private PlaylistOrder() {}

    static String between(String lower, String upper) {
        if (lower != null) {
            validate(lower);
        }
        if (upper != null) {
            validate(upper);
        }
        if (lower != null && upper != null && lower.compareTo(upper) >= 0) {
            throw new IllegalArgumentException("The lower playlist rank must precede the upper rank.");
        }
        if (lower == null && upper == null) {
            return "a";
        }

        String candidate;
        if (lower == null) {
            candidate = before(upper);
        } else if (upper == null) {
            candidate = after(lower);
        } else {
            candidate = betweenExisting(lower, upper);
        }
        return candidate != null && candidate.length() <= MAX_KEY_LENGTH ? candidate : null;
    }

    static String at(int index, int size) {
        validateIndex(index, size);
        int width = 1;
        BigInteger max = BASE.pow(width).subtract(BigInteger.ONE);
        BigInteger divisor = BigInteger.valueOf((long) size + 1);
        while (max.divide(divisor).compareTo(BigInteger.TWO) < 0) {
            width++;
            max = BASE.pow(width).subtract(BigInteger.ONE);
        }
        BigInteger spacing = max.divide(divisor);
        return format(spacing.multiply(BigInteger.valueOf((long) index + 1)), width);
    }

    static String temporaryAt(int index, int size) {
        validateIndex(index, size);
        return "~" + index;
    }

    private static String before(String upper) {
        if (upper.length() == 1 && upper.charAt(0) == 'a') {
            return null;
        }
        char first = upper.charAt(0);
        if (first == 'a') {
            return "a";
        }
        return String.valueOf((char) ('a' + (first - 'a') / 2));
    }

    private static String after(String lower) {
        char last = lower.charAt(lower.length() - 1);
        if (last < 'z') {
            return lower.substring(0, lower.length() - 1) + (char) (last + 1);
        }
        return lower + "a";
    }

    private static String betweenExisting(String lower, String upper) {
        int common = 0;
        while (common < lower.length()
                && common < upper.length()
                && lower.charAt(common) == upper.charAt(common)) {
            common++;
        }

        if (common == lower.length()) {
            String upperSuffix = upper.substring(common);
            char first = upperSuffix.charAt(0);
            if (first == 'a' && upperSuffix.length() > 1) {
                return lower + "a";
            }
            if (first == 'a') {
                return null;
            }
            return lower + (char) ('a' + (first - 'a') / 2);
        }

        int lowerDigit = lower.charAt(common) - 'a';
        int upperDigit = upper.charAt(common) - 'a';
        if (upperDigit - lowerDigit > 1) {
            return lower.substring(0, common) + (char) ('a' + (lowerDigit + upperDigit) / 2);
        }
        return lower + "z";
    }

    private static void validateIndex(int index, int size) {
        if (index < 0 || size <= 0 || index >= size) {
            throw new IllegalArgumentException("Rank index must be within the playlist size.");
        }
    }

    private static void validate(String key) {
        if (key.isEmpty() || key.length() > MAX_KEY_LENGTH) {
            throw new IllegalArgumentException("Playlist rank keys must have a supported length.");
        }
        for (int i = 0; i < key.length(); i++) {
            char character = key.charAt(i);
            if (character < 'a' || character > 'z') {
                throw new IllegalArgumentException("Playlist rank keys may contain lowercase letters only.");
            }
        }
    }

    private static String format(BigInteger value, int width) {
        char[] characters = new char[width];
        for (int i = width - 1; i >= 0; i--) {
            BigInteger[] quotientAndRemainder = value.divideAndRemainder(BASE);
            characters[i] = (char) ('a' + quotientAndRemainder[1].intValue());
            value = quotientAndRemainder[0];
        }
        if (value.signum() != 0) {
            throw new IllegalArgumentException("Playlist rank value exceeds the key width.");
        }
        return new String(characters);
    }
}
