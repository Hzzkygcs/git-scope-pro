package utils;

import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.openapi.vcs.FilePath;
import com.intellij.openapi.vcs.VcsException;
import com.intellij.openapi.vcs.changes.ContentRevision;
import com.intellij.openapi.vcs.history.VcsRevisionNumber;
import implementation.gutter.Range;
import implementation.gutter.RangesBuilder;
import model.AuthorFilter;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import system.Defs;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Scope base revision of a file under an author filter: the base content with the hunks the filter
 * hides already applied, so diffing it against HEAD or the working tree shows only the kept hunks.
 * The diff, the gutter and change navigation all read the base through this revision.
 *
 * <p>A hunk's authors are the blamed authors of its HEAD lines (commits in base..HEAD only) plus
 * the authors whose commits in that range removed its base lines, and it is kept by the same rule as
 * whole files ({@link GitUtil#keepsAuthors}). On any failure the plain base content is used.
 */
public final class AuthorFilteredRevision implements ContentRevision {
    private static final Logger LOG = Defs.getLogger(AuthorFilteredRevision.class);

    /** Reads who wrote and removed the file's lines (see {@link GitUtil#readFileAuthorship}). */
    @FunctionalInterface
    public interface LineAuthors {
        @NotNull GitUtil.FileAuthorship read() throws VcsException;
    }

    private final ContentRevision base;
    private final ContentRevision head;
    private final String relativePath;
    private final AuthorFilter filter;
    private final LineAuthors lineAuthors;
    private volatile String content;

    public AuthorFilteredRevision(@NotNull ContentRevision base, @NotNull ContentRevision head,
                                  @NotNull String relativePath, @NotNull AuthorFilter filter,
                                  @NotNull LineAuthors lineAuthors) {
        this.base = base;
        this.head = head;
        this.relativePath = relativePath;
        this.filter = filter;
        this.lineAuthors = lineAuthors;
    }

    /**
     * Whether the filter hides every hunk, so the file no longer differs from HEAD. Reads (and keeps)
     * the narrowed content; false when it cannot be read.
     */
    public boolean hidesEverything() {
        try {
            String narrowed = getContent();
            String headContent = head.getContent();
            return narrowed != null && headContent != null
                    && narrowed.equals(StringUtil.convertLineSeparators(headContent));
        } catch (VcsException e) {
            return false;
        }
    }

    /** Cache key of the filter this revision applies, so cached diffs rebuild when it changes. */
    public @NotNull String filterKey() {
        return AuthorFilter.cacheKey(filter);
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
            result = filter(StringUtil.convertLineSeparators(baseContent), StringUtil.convertLineSeparators(headContent),
                    lineAuthors.read(), filter);
        } catch (VcsException | RuntimeException e) {
            if (e instanceof com.intellij.openapi.progress.ProcessCanceledException pce) throw pce;
            LOG.warn("Author filter could not narrow the diff of " + relativePath + ", showing all of it: "
                    + e.getMessage());
            result = baseContent;
        }
        content = result;
        return result;
    }

    /** Base content with the hunks of {@code base -> head} that {@code filter} hides already applied. */
    static @NotNull String filter(@NotNull String base, @NotNull String head, @NotNull GitUtil.FileAuthorship authorship,
                                  @NotNull AuthorFilter filter) {
        List<Range> ranges = RangesBuilder.INSTANCE.createRanges(head, base);
        String[] baseLines = base.split("\n", -1);
        return applyHidden(base, head, ranges, range -> GitUtil.keepsAuthors(
                hunkAuthors(range, baseLines, authorship), filter.emails(), filter.exclude()));
    }

    /** Authors who wrote the hunk's HEAD lines or removed its base lines. */
    static @NotNull Set<String> hunkAuthors(@NotNull Range range, @NotNull String[] baseLines,
                                            @NotNull GitUtil.FileAuthorship authorship) {
        Set<String> authors = new HashSet<>();
        List<String> lineAuthors = authorship.lineAuthors();
        for (int line = range.getLine1(); line < range.getLine2() && line < lineAuthors.size(); line++) {
            String author = lineAuthors.get(line);
            if (author != null) authors.add(author);
        }
        for (int line = range.getVcsLine1(); line < range.getVcsLine2() && line < baseLines.length; line++) {
            authors.addAll(authorship.removedBy().getOrDefault(GitUtil.stripCr(baseLines[line]), Set.of()));
        }
        return authors;
    }

    /**
     * Rebuilds {@code base}, replacing each range {@code keep} rejects with its {@code head} lines.
     * Lines are split on "\n" with the trailing empty line kept, so joining restores the text exactly.
     */
    static @NotNull String applyHidden(@NotNull String base, @NotNull String head, @NotNull List<Range> ranges,
                                       @NotNull Predicate<Range> keep) {
        String[] baseLines = base.split("\n", -1);
        String[] headLines = head.split("\n", -1);
        List<String> result = new ArrayList<>(baseLines.length);
        int baseLine = 0;
        for (Range range : ranges) {
            while (baseLine < range.getVcsLine1()) result.add(baseLines[baseLine++]);
            if (keep.test(range)) {
                while (baseLine < range.getVcsLine2()) result.add(baseLines[baseLine++]);
            } else {
                for (int line = range.getLine1(); line < range.getLine2(); line++) result.add(headLines[line]);
                baseLine = range.getVcsLine2();
            }
        }
        while (baseLine < baseLines.length) result.add(baseLines[baseLine++]);
        return String.join("\n", result);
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
