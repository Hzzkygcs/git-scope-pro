package review;

import implementation.gutter.Range;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;

public class LineMapTest {

    /** PR: a b c d e. Shown: a X Y b C d (two lines inserted, c changed, e deleted). */
    private final LineMap map = new LineMap(
            List.of(new Range(1, 3, 1, 1), new Range(4, 5, 2, 3), new Range(6, 6, 4, 5)), 5, 6);

    @Test
    public void mapsUnchangedLinesBothWays() {
        int[][] pairs = {{0, 0}, {1, 3}, {3, 5}};
        for (int[] pair : pairs) {
            assertEquals(pair[1], map.toShown(pair[0]));
            assertEquals(pair[0], map.toPr(pair[1]));
        }
    }

    @Test
    public void hasNoCounterpartForChangedOrMissingLines() {
        for (int line : new int[]{-1, 2, 4, 5}) assertEquals(-1, map.toShown(line));
        for (int line : new int[]{-1, 1, 2, 4, 6}) assertEquals(-1, map.toPr(line));
    }

    @Test
    public void countsLinesLikeGit() {
        assertEquals(0, LineMap.countLines(""));
        assertEquals(1, LineMap.countLines("a\n"));
        assertEquals(2, LineMap.countLines("a\nb"));
    }
}
