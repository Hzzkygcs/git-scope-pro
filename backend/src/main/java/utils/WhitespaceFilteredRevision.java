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
 * Scope base revision of a file with its whitespace-only hunks hidden: those hunks take their HEAD
 * lines, so diffing it against HEAD or the working tree leaves them out. The diff, the gutter and
 * change navigation all read the base through this revision.
 *
 * <p>A hunk is whitespace-only when it has as many base lines as HEAD lines and each pair is equal
 * once all whitespace is removed, matching {@code git diff -w} (an added or removed blank line still
 * counts). Line counts are kept, so base line numbers stay valid. On any failure the plain base
 * content is used.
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

    /** {@code base} with the whitespace-only hunks of {@code base -> head} replaced by their HEAD lines. */
    static @NotNull String filter(@NotNull String base, @NotNull String head) {
        List<Range> ranges = RangesBuilder.INSTANCE.createRanges(head, base);
        String[] baseLines = base.split("\n", -1);
        String[] headLines = head.split("\n", -1);
        return AuthorFilteredRevision.applyHidden(base, head, ranges,
                range -> !isWhitespaceOnly(range, baseLines, headLines));
    }

    /** Whether the hunk only changes whitespace within its lines. */
    static boolean isWhitespaceOnly(@NotNull Range range, @NotNull String[] baseLines, @NotNull String[] headLines) {
        int count = range.getLine2() - range.getLine1();
        if (count != range.getVcsLine2() - range.getVcsLine1()) return false;
        for (int i = 0; i < count; i++) {
            if (!stripWhitespace(baseLines[range.getVcsLine1() + i]).equals(stripWhitespace(headLines[range.getLine1() + i]))) {
                return false;
            }
        }
        return true;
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
