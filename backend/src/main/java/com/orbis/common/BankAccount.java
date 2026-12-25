package com.orbis.common;

import java.math.BigInteger;
import java.util.Map;
import java.util.regex.Pattern;

/** IBAN (ISO 13616) and BIC (ISO 9362) normalization and validation. */
public final class BankAccount {
    private BankAccount() {}

    private static final Pattern BIC = Pattern.compile("[A-Z]{4}[A-Z]{2}[A-Z0-9]{2}([A-Z0-9]{3})?");
    private static final Pattern IBAN_SHAPE = Pattern.compile("[A-Z]{2}[0-9]{2}[A-Z0-9]{11,30}");
    private static final BigInteger NINETY_SEVEN = BigInteger.valueOf(97);

    /** IBAN length per country (SWIFT IBAN registry); countries not listed are checked by checksum and the general 15–34 length only. */
    private static final Map<String, Integer> LENGTH = Map.ofEntries(
            Map.entry("AD", 24), Map.entry("AE", 23), Map.entry("AL", 28), Map.entry("AT", 20), Map.entry("AZ", 28), Map.entry("BA", 20),
            Map.entry("BE", 16), Map.entry("BG", 22), Map.entry("BH", 22), Map.entry("BR", 29), Map.entry("CH", 21), Map.entry("CR", 22),
            Map.entry("CY", 28), Map.entry("CZ", 24), Map.entry("DE", 22), Map.entry("DK", 18), Map.entry("DO", 28), Map.entry("EE", 20),
            Map.entry("EG", 29), Map.entry("ES", 24), Map.entry("FI", 18), Map.entry("FO", 18), Map.entry("FR", 27), Map.entry("GB", 22),
            Map.entry("GE", 22), Map.entry("GI", 23), Map.entry("GL", 18), Map.entry("GR", 27), Map.entry("GT", 28), Map.entry("HR", 21),
            Map.entry("HU", 28), Map.entry("IE", 22), Map.entry("IL", 23), Map.entry("IS", 26), Map.entry("IT", 27), Map.entry("JO", 30),
            Map.entry("KW", 30), Map.entry("KZ", 20), Map.entry("LB", 28), Map.entry("LI", 21), Map.entry("LT", 20), Map.entry("LU", 20),
            Map.entry("LV", 21), Map.entry("MC", 27), Map.entry("MD", 24), Map.entry("ME", 22), Map.entry("MK", 19), Map.entry("MR", 27),
            Map.entry("MT", 31), Map.entry("MU", 30), Map.entry("NL", 18), Map.entry("NO", 15), Map.entry("PK", 24), Map.entry("PL", 28),
            Map.entry("PS", 29), Map.entry("PT", 25), Map.entry("QA", 29), Map.entry("RO", 24), Map.entry("RS", 22), Map.entry("SA", 24),
            Map.entry("SE", 24), Map.entry("SI", 19), Map.entry("SK", 24), Map.entry("SM", 27), Map.entry("TN", 24), Map.entry("TR", 26),
            Map.entry("UA", 29), Map.entry("VA", 22), Map.entry("VG", 24), Map.entry("XK", 20));

    /** Removes spaces and makes upper case; null and blank give null. */
    public static String normalize(String s) {
        if (s == null) return null;
        String n = s.replaceAll("[\\s-]", "").toUpperCase();
        return n.isEmpty() ? null : n;
    }

    public static boolean isValidIban(String raw) {
        String iban = normalize(raw);
        if (iban == null || iban.length() < 15 || iban.length() > 34 || !IBAN_SHAPE.matcher(iban).matches()) return false;
        Integer expected = LENGTH.get(iban.substring(0, 2));
        if (expected != null && expected != iban.length()) return false;
        String rearranged = iban.substring(4) + iban.substring(0, 4);
        StringBuilder digits = new StringBuilder();
        for (char c : rearranged.toCharArray()) digits.append(Character.isDigit(c) ? String.valueOf(c) : String.valueOf(c - 'A' + 10));
        return new BigInteger(digits.toString()).mod(NINETY_SEVEN).intValue() == 1;
    }

    public static boolean isValidBic(String raw) {
        String bic = normalize(raw);
        return bic != null && BIC.matcher(bic).matches();
    }

    /** Normalized IBAN, or a 422 INVALID_IBAN. Null stays null. */
    public static String requireIban(String raw) {
        String n = normalize(raw);
        if (n != null && !isValidIban(n)) throw BusinessException.rule("INVALID_IBAN", "The IBAN " + raw.trim() + " is not valid (wrong length or check digits)");
        return n;
    }

    /** Normalized BIC, or a 422 INVALID_BIC. Null stays null. */
    public static String requireBic(String raw) {
        String n = normalize(raw);
        if (n != null && !isValidBic(n)) throw BusinessException.rule("INVALID_BIC", "The BIC " + raw.trim() + " is not valid (8 or 11 letters and digits)");
        return n;
    }

    /** IBAN in groups of four, as printed. */
    public static String format(String iban) {
        if (iban == null) return null;
        return iban.replaceAll("(.{4})(?!$)", "$1 ");
    }
}
