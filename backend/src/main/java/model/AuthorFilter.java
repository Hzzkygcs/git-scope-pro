package model;

import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Locale;
import java.util.TreeSet;

/**
 * Per-tab author filter for scope changes.
 * With {@code exclude == false} only files touched by the listed authors are shown ("focus");
 * with {@code exclude == true} files touched only by the listed authors are hidden.
 *
 * @param emails  author emails (lower case) the filter is about
 * @param exclude whether the listed authors are hidden instead of focused
 */
public record AuthorFilter(List<String> emails, boolean exclude) {

    public AuthorFilter {
        TreeSet<String> normalized = new TreeSet<>();
        if (emails != null) {
            emails.forEach(e -> normalized.add(e.toLowerCase(Locale.ROOT)));
        }
        emails = List.copyOf(normalized);
    }

    /** Whether the filter would change anything; an empty selection means the plain diff. */
    public static boolean isActive(@Nullable AuthorFilter filter) {
        return filter != null && !filter.emails().isEmpty();
    }

    /** Stable key used to keep differently filtered results apart in the changes cache. */
    public static String cacheKey(@Nullable AuthorFilter filter) {
        if (!isActive(filter)) {
            return "";
        }
        return (filter.exclude() ? "-" : "+") + String.join(",", filter.emails());
    }
}
