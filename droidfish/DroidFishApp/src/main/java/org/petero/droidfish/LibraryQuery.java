package org.petero.droidfish;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/** One search-box edit, shared by all rows in the current library index. */
final class LibraryQuery {
    private static final Pattern SPACE = Pattern.compile("[\\s\\p{Z}]+");
    private static final Pattern LATIN_ACCENTS = Pattern.compile("([a-z])\\p{Mn}+");
    private final String[] terms;

    LibraryQuery(String input) {
        terms = SPACE.split(fold(input.trim()));
    }

    // Only fold accents on Latin base letters. Stripping every mark changes
    // letters in other scripts (for instance, Japanese voiced kana).
    static String fold(String text) {
        String decomposed = Normalizer.normalize(text.toLowerCase(Locale.ROOT), Normalizer.Form.NFD);
        String plain = LATIN_ACCENTS.matcher(decomposed).replaceAll("$1");
        return Normalizer.normalize(plain, Normalizer.Form.NFC);
    }

    boolean matches(String indexedText) {
        for (String term : terms)
            if (!indexedText.contains(term))
                return false;
        return true;
    }
}
