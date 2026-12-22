package org.petero.droidfish;

import android.text.TextUtils;

import java.io.IOException;
import java.text.Normalizer;
import java.util.Collections;
import java.util.Set;
import java.util.TreeSet;

import static java.nio.charset.StandardCharsets.UTF_8;

/** Per-game memberships. A name is available as long as at least one game uses it. */
final class LibraryGroups {
    private static final int MAX_NAMES = 8, MAX_LENGTH = 40;
    static final int MAX_FIELD_BYTES = MAX_NAMES * (4 * MAX_LENGTH + 2);
    static final class Invalid extends IOException { }
    static final LibraryGroups EMPTY = new LibraryGroups();

    final Set<String> collections, tags;

    private LibraryGroups() {
        collections = tags = Collections.emptySet();
    }

    LibraryGroups(String collections, String tags) throws Invalid {
        this.collections = parse(collections);
        this.tags = parse(tags);
    }

    private static Set<String> parse(String field) throws Invalid {
        TreeSet<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (String part : field.split(",")) {
            String name = Normalizer.normalize(part.trim(), Normalizer.Form.NFC);
            if (name.isEmpty()) continue;
            if (name.codePointCount(0, name.length()) > MAX_LENGTH || !UTF_8.newEncoder().canEncode(name))
                throw new Invalid();
            for (int i = 0; i < name.length(); i++)
                if (Character.isISOControl(name.charAt(i))) throw new Invalid();
            names.add(name);
            if (names.size() > MAX_NAMES) throw new Invalid();
        }
        return Collections.unmodifiableSet(names);
    }

    boolean isEmpty() { return collections.isEmpty() && tags.isEmpty(); }
    String collectionsText() { return TextUtils.join(", ", collections); }
    String tagsText() { return TextUtils.join(", ", tags); }

    LibraryGroups without(LibraryGroups other) throws Invalid {
        return new LibraryGroups(remaining(collections, other.collections), remaining(tags, other.tags));
    }

    private static String remaining(Set<String> current, Set<String> removed) {
        TreeSet<String> kept = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (String name : current)
            if (!removed.contains(name)) kept.add(name);
        return TextUtils.join(", ", kept);
    }

    LibraryGroups union(LibraryGroups other) throws Invalid {
        return new LibraryGroups(collectionsText() + "," + other.collectionsText(),
                tagsText() + "," + other.tagsText());
    }
}
