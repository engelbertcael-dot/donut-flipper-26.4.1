package com.donutflipper.util;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses and formats DonutSMP currency amounts (e.g. $12.5M, 450K, $1.2B, $1,500,000).
 */
public final class PriceFormat {
    private static final Pattern NUMBER_PATTERN = Pattern.compile(
            "(?<![a-zA-Z0-9])\\$?\\s*([0-9]{1,3}(?:,[0-9]{3})*(?:\\.[0-9]+)?|[0-9]+(?:\\.[0-9]+)?)\\s*([kKmMbBtT])?(?![a-zA-Z0-9])"
    );

    private static final Pattern LABELED_PRICE_PATTERN = Pattern.compile(
            "(?i)(?:price|cost|buy\\s*now|bin|amount|bid|selling\\s*for)\\s*[:\\-]?\\s*\\$?\\s*([0-9]{1,3}(?:,[0-9]{3})*(?:\\.[0-9]+)?|[0-9]+(?:\\.[0-9]+)?)\\s*([kKmMbBtT])?"
    );

    private static final Pattern WORTH_PRICE_PATTERN = Pattern.compile(
            "(?i)(?:sell\\s*(?:price|value|for)|worth|value)\\s*[:\\-]?\\s*\\$?\\s*([0-9]{1,3}(?:,[0-9]{3})*(?:\\.[0-9]+)?|[0-9]+(?:\\.[0-9]+)?)\\s*([kKmMbBtT])?"
    );

    private static final Pattern DOLLAR_PATTERN = Pattern.compile(
            "\\$\\s*([0-9]{1,3}(?:,[0-9]{3})*(?:\\.[0-9]+)?|[0-9]+(?:\\.[0-9]+)?)\\s*([kKmMbBtT])?"
    );

    private PriceFormat() {
    }

    /**
     * Strips Minecraft section formatting codes (§a, §l, §x§r§r§g§g§b§b, etc.).
     */
    public static String stripFormatting(String input) {
        if (input == null || input.isEmpty()) return "";
        StringBuilder sb = new StringBuilder(input.length());
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if ((c == '§' || c == '&') && i + 1 < input.length()) {
                i++;
                continue;
            }
            sb.append(c);
        }
        return sb.toString().trim();
    }

    /**
     * Parses a user-entered price string such as "450m", "$12.5k", "1.2b", "1,250,000".
     * Returns -1 if invalid or non-positive.
     */
    public static double parseInput(String raw) {
        if (raw == null) return -1;
        String clean = stripFormatting(raw).replace("$", "").replace(",", "").trim();
        if (clean.isEmpty()) return -1;

        Matcher m = NUMBER_PATTERN.matcher(clean);
        if (!m.matches()) {
            return -1;
        }
        return extractMatch(m.group(1), m.group(2));
    }

    /**
     * Extracts a labeled auction price from a lore line (e.g. "Price: $12.5M" or "Cost: 500k").
     * Returns -1 if no labeled price is found.
     */
    public static double extractLabeledPrice(String loreLine) {
        String clean = stripFormatting(loreLine);
        if (clean.isEmpty()) return -1;
        String lower = clean.toLowerCase(Locale.ROOT);
        // Never confuse a "Sell Price:" / "Worth:" line with the AH buy price
        if (lower.contains("sell price") || lower.contains("sell value") || lower.contains("worth")) {
            return -1;
        }
        Matcher m = LABELED_PRICE_PATTERN.matcher(clean);
        if (m.find()) {
            return extractMatch(m.group(1), m.group(2));
        }
        return -1;
    }

    /**
     * Extracts a /sell or /worth value from item lore or chat (e.g. "Value: $40K", "Worth: $1,250", "Sell Price: $500").
     * Returns -1 if not present or $0.
     */
    public static double extractWorthPrice(String line) {
        String clean = stripFormatting(line);
        if (clean.isEmpty()) return -1;
        Matcher m = WORTH_PRICE_PATTERN.matcher(clean);
        if (m.find()) {
            return extractMatch(m.group(1), m.group(2));
        }
        return -1;
    }

    /**
     * Extracts a dollar-prefixed price from a lore line (e.g. "$450K" or "$12,500,000").
     * Ignores lines that clearly look like tax, fees, worth, or unrelated stats.
     */
    public static double extractDollarPrice(String loreLine) {
        String clean = stripFormatting(loreLine);
        if (clean.isEmpty()) return -1;
        String lower = clean.toLowerCase(Locale.ROOT);
        if (lower.contains("tax") || lower.contains("fee") || lower.contains("balance")
                || lower.contains("profit") || lower.contains("worth") || lower.contains("value")
                || lower.contains("sell")) {
            return -1;
        }
        Matcher m = DOLLAR_PATTERN.matcher(clean);
        if (m.find()) {
            return extractMatch(m.group(1), m.group(2));
        }
        return -1;
    }

    private static double extractMatch(String numStr, String suffix) {
        if (numStr == null) return -1;
        try {
            double val = Double.parseDouble(numStr.replace(",", ""));
            if (!Double.isFinite(val) || val <= 0) return -1;
            if (suffix != null && !suffix.isEmpty()) {
                val *= switch (Character.toLowerCase(suffix.charAt(0))) {
                    case 'k' -> 1_000.0;
                    case 'm' -> 1_000_000.0;
                    case 'b' -> 1_000_000_000.0;
                    case 't' -> 1_000_000_000_000.0;
                    default -> 1.0;
                };
            }
            return val;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /**
     * Formats a currency value cleanly with shorthand suffixes ($450, $12.5K, $3.4M, $1.25B).
     */
    public static String format(double amount) {
        if (!Double.isFinite(amount)) return "$0";
        boolean negative = amount < 0;
        double abs = Math.abs(amount);
        String prefix = negative ? "-$" : "$";

        if (abs >= 1_000_000_000_000.0) {
            return prefix + trimZeros(abs / 1_000_000_000_000.0) + "T";
        }
        if (abs >= 1_000_000_000.0) {
            return prefix + trimZeros(abs / 1_000_000_000.0) + "B";
        }
        if (abs >= 1_000_000.0) {
            return prefix + trimZeros(abs / 1_000_000.0) + "M";
        }
        if (abs >= 1_000.0) {
            return prefix + trimZeros(abs / 1_000.0) + "K";
        }
        return prefix + String.format(Locale.US, "%.0f", abs);
    }

    /**
     * Formats signed profit (+$4.2M or -$500K).
     */
    public static String formatSigned(double amount) {
        if (amount >= 0) {
            return "+" + format(amount);
        }
        return format(amount);
    }

    /**
     * Formats short input-friendly string without '$' (e.g. "12.5M", "500K").
     */
    public static String formatEditable(double amount) {
        String formatted = format(amount);
        return formatted.startsWith("$") ? formatted.substring(1) : formatted;
    }

    private static String trimZeros(double val) {
        if (val >= 100.0) {
            return String.format(Locale.US, "%.1f", val).replaceAll("\\.0$", "");
        }
        String s = String.format(Locale.US, "%.2f", val);
        return s.replaceAll("0+$", "").replaceAll("\\.$", "");
    }
}
