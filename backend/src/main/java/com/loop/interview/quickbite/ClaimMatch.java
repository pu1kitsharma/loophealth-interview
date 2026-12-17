package com.loop.interview.quickbite;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import static com.loop.interview.quickbite.RefundPolicy.Kind;

// Use only the current customer message and database lines. Never use model text as evidence.
final class ClaimMatch {
    private static final Pattern ORDER = Pattern.compile("\\bo[0-9]+\\b");
    private static final Pattern DELAY = Pattern.compile("\\b(late|delayed|delay|late delivery)\\b");

    private static String words(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT)
            .replaceAll("[^\\p{L}\\p{M}\\p{N}]+", " ").strip();
    }

    static boolean matches(String message, String order, Kind kind, Integer line, List<AgentTools.Item> items) {
        String text = " " + words(message) + " ";
        if (ORDER.matcher(text).results().anyMatch(m -> !m.group().equalsIgnoreCase(order))) return false;
        if (kind == Kind.LATE) return DELAY.matcher(text).find() && !text.contains(" missing ");

        var mentioned = items.stream().filter(i -> text.contains(" " + words(i.name()) + " ")).toList();
        if (mentioned.size() != 1 || !line.equals(mentioned.getFirst().lineId())) return false;
        String item = Pattern.quote(words(mentioned.getFirst().name()));
        String issue = kind == Kind.MISSING ? "(?:missing|absent|not delivered|not received|left out)"
                                            : "(?:wrong|incorrect)";
        // An unrelated mention such as "Paneer Roll arrived but Gulab Jamun was missing" is insufficient.
        return Pattern.compile(" (?:" + item + " (?:(?:was|is|went|was the|is the) )?" + issue
            + "|" + issue + " (?:(?:my|the|a|an) )?" + item + ") ").matcher(text).find();
    }
}
