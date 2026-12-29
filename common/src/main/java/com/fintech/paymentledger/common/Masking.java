package com.fintech.paymentledger.common;

public final class Masking {
    private Masking() {}

    /** Keeps only the last 4 characters of a sensitive token/reference. */
    public static String mask(String value) {
        if (value == null || value.isBlank()) return value;
        if (value.length() <= 4) return "****";
        return "*".repeat(value.length() - 4) + value.substring(value.length() - 4);
    }
}

