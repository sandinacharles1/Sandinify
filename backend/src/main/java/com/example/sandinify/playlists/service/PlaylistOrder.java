package com.example.sandinify.playlists.service;

import java.math.BigInteger;

final class PlaylistOrder {

    static final int KEY_WIDTH = 38;
    private static final BigInteger BASE = BigInteger.valueOf(26);
    private static final BigInteger MAX = BASE.pow(KEY_WIDTH).subtract(BigInteger.ONE);

    private PlaylistOrder() {}

    static String between(String lower, String upper) {
        BigInteger low = lower == null ? BigInteger.ZERO : parse(lower);
        BigInteger high = upper == null ? MAX : parse(upper);
        if (high.subtract(low).compareTo(BigInteger.ONE) <= 0) {
            return null;
        }
        return format(low.add(high).divide(BigInteger.TWO), KEY_WIDTH);
    }

    static String at(int index, int size) {
        return format(spacedValue(index, size, KEY_WIDTH), KEY_WIDTH);
    }

    static String temporaryAt(int index, int size) {
        int width = KEY_WIDTH - 1;
        return "Z" + format(spacedValue(index, size, width), width);
    }

    private static BigInteger spacedValue(int index, int size, int width) {
        if (index < 0 || size <= 0 || index >= size) {
            throw new IllegalArgumentException("Rank index must be within the playlist size.");
        }
        BigInteger max = BASE.pow(width).subtract(BigInteger.ONE);
        BigInteger spacing = max.divide(BigInteger.valueOf((long) size + 1));
        return spacing.multiply(BigInteger.valueOf((long) index + 1));
    }

    private static BigInteger parse(String key) {
        if (key.length() != KEY_WIDTH) {
            throw new IllegalArgumentException("Playlist rank keys must have a fixed width.");
        }
        BigInteger value = BigInteger.ZERO;
        for (int i = 0; i < key.length(); i++) {
            char character = key.charAt(i);
            if (character < 'a' || character > 'z') {
                throw new IllegalArgumentException("Playlist rank keys may contain lowercase letters only.");
            }
            value = value.multiply(BASE).add(BigInteger.valueOf(character - 'a'));
        }
        return value;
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
