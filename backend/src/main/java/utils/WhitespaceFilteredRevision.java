package utils;

import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.openapi.vcs.FilePath;
import com.intellij.openapi.vcs.VcsException;
import com.intellij.openapi.vcs.changes.ContentRevision;
import com.intellij.openapi.vcs.history.VcsRevisionNumber;
import implementation.gutter.Range;
import implementation.gutter.RangesBuilder;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import system.Defs;

import java.util.List;

/**
 * Scope base revision of a file with its whitespace-only line changes hidden: each base line that
 * a diff ignoring whitespace pairs with a HEAD line takes that HEAD line, so diffing it against HEAD
 * or the working tree leaves it out, even next to lines that were really added or edited. The diff,
 * the gutter and change navigation all read the base through this revision.
 *
 * <p>Like {@code git diff -w}, an added or removed blank line still counts. Line counts are kept, so
 * base line numbers stay valid. On any failure the plain base content is used.
 */
public final class WhitespaceFilteredRevision implements ContentRevision {
    private static final Logger LOG = Defs.getLogger(WhitespaceFilteredRevision.class);

    /** Marker added to the revision's cache keys, so cached diffs rebuild when the option changes. */
    public static final String FILTER_KEY = "ignore-whitespace";

    private final ContentRevision base;
    private final ContentRevision head;
    private volatile String content;

    public WhitespaceFilteredRevision(@NotNull ContentRevision base, @NotNull ContentRevision head) {
        this.base = base;
        this.head = head;
    }

    @Override
    public @Nullable String getContent() throws VcsException {
        String result = content;
        if (result != null) return result;
        String baseContent = base.getContent();
        if (baseContent == null) return null;
        try {
            String headContent = head.getContent();
            if (headContent == null) return baseContent;
            result = filter(StringUtil.convertLineSeparators(baseContent), StringUtil.convertLineSeparators(headContent));
        } catch (VcsException | RuntimeException e) {
            if (e instanceof com.intellij.openapi.progress.ProcessCanceledException pce) throw pce;
            LOG.warn("Could not hide whitespace-only changes of " + base.getFile().getPath() + ", showing all of them: "
                    + e.getMessage());
            result = baseContent;
        }
        content = result;
        return result;
    }

    /** The revision this one narrows, e.g. an {@link AuthorFilteredRevision}. */
    public @NotNull ContentRevision getBase() {
        return base;
    }

    /** {@code base} with the lines that only differ from HEAD in whitespace replaced by their HEAD lines. */
    static @NotNull String filter(@NotNull String base, @NotNull String head) {
        return alignToHead(base, head, RangesBuilder.INSTANCE.createRangesIgnoringWhitespace(head, base));
    }

    /**
     * Rebuilds {@code base} from a whole-file diff that ignores whitespace ({@code changes}, as
     * {@link RangesBuilder#createRangesIgnoringWhitespace} returns): lines inside a change keep their
     * base text, and every line between changes, which pairs with a HEAD line equal but for
     * whitespace, takes that HEAD line. Aligning the whole file, like {@code git diff -w}, also hides
     * lines whose plain diff pairs them with the wrong lines, e.g. code moved into a new function.
     * Returns {@code base} unchanged if the changes do not describe the two texts.
     */
    static @NotNull String alignToHead(@NotNull String base, @NotNull String head, @NotNull List<Range> changes) {
        String[] result = base.split("\n", -1);
        String[] headLines = head.split("\n", -1);
        int baseLine = 0;
        int headLine = 0;
        for (int i = 0; i <= changes.size(); i++) {
            Range change = i < changes.size() ? changes.get(i) : null;
            int baseEnd = change == null ? result.length : change.getVcsLine1();
            int headEnd = change == null ? headLines.length : change.getLine1();
            if (baseEnd - baseLine != headEnd - headLine) return base;
            for (; baseLine < baseEnd; baseLine++, headLine++) {
                if (!stripWhitespace(result[baseLine]).equals(stripWhitespace(headLines[headLine]))) return base;
                result[baseLine] = headLines[headLine];
            }
            if (change != null) {
                baseLine = change.getVcsLine2();
                headLine = change.getLine2();
            }
        }
        return String.join("\n", result);
    }

    private static @NotNull String stripWhitespace(@NotNull String line) {
        StringBuilder result = new StringBuilder(line.length());
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (!Character.isWhitespace(c)) result.append(c);
        }
        return result.toString();
    }

    @Override
    public @NotNull FilePath getFile() {
        return base.getFile();
    }

    @Override
    public @NotNull VcsRevisionNumber getRevisionNumber() {
        return base.getRevisionNumber();
    }
}
