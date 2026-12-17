package review;

import com.intellij.openapi.util.text.StringUtil;
import implementation.gutter.Range;
import implementation.gutter.RangesBuilder;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Translates 0-based lines between a file as the pull request has it and the same file as the diff
 * shows it, which differs by local edits or an author filter. Changed lines have no counterpart.
 */
final class LineMap {

    private final List<Range> ranges;
    private final int prLines;
    private final int shownLines;

    LineMap(@NotNull List<Range> ranges, int prLines, int shownLines) {
        this.ranges = ranges;
        this.prLines = prLines;
        this.shownLines = shownLines;
    }

    /** Returns null when the two versions are too different to compare. Both texts use {@code \n}. */
    static @Nullable LineMap create(@NotNull CharSequence pr, @NotNull CharSequence shown) {
        List<Range> ranges = RangesBuilder.INSTANCE.createRanges(shown, pr);
        // The builder also answers "no differences" when it gave up on a big diff.
        if (ranges.isEmpty() && !StringUtil.equals(pr, shown)) return null;
        return new LineMap(ranges, countLines(pr), countLines(shown));
    }

    /** Line in the shown file, or -1. */
    int toShown(int prLine) {
        int shift = 0;
        for (Range range : ranges) {
            if (prLine < range.getVcsLine1()) break;
            if (prLine < range.getVcsLine2()) return -1;
            shift = range.getLine2() - range.getVcsLine2();
        }
        return prLine >= 0 && prLine < prLines ? prLine + shift : -1;
    }

    /** Line in the pull request's file, or -1. */
    int toPr(int shownLine) {
        int shift = 0;
        for (Range range : ranges) {
            if (shownLine < range.getLine1()) break;
            if (shownLine < range.getLine2()) return -1;
            shift = range.getVcsLine2() - range.getLine2();
        }
        int prLine = shownLine + shift;
        return shownLine >= 0 && shownLine < shownLines && prLine < prLines ? prLine : -1;
    }

    /** Number of lines a host counts: a trailing line break does not start another one. */
    static int countLines(@NotNull CharSequence text) {
        if (text.isEmpty()) return 0;
        int breaks = StringUtil.countNewLines(text);
        return StringUtil.endsWithChar(text, '\n') ? breaks : breaks + 1;
    }
}
