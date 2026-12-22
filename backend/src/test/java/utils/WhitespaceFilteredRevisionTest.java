package utils;

import implementation.gutter.Range;
import org.junit.Test;

import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class WhitespaceFilteredRevisionTest {

    private static boolean whitespaceOnly(String base, String head, Range range) {
        return WhitespaceFilteredRevision.isWhitespaceOnly(range, base.split("\n", -1), head.split("\n", -1));
    }

    @Test
    public void detectsIndentationAndInnerSpacingChanges() {
        assertTrue(whitespaceOnly("a\nif (x) {\n", "a\n    if(x)  {\t\n", new Range(1, 2, 1, 2)));
        assertTrue(whitespaceOnly("a\r\nb", "a\nb", new Range(0, 1, 0, 1)));
    }

    @Test
    public void keepsRealChangesAndBlankLineInsertions() {
        assertFalse(whitespaceOnly("a\nb\n", "a\nc\n", new Range(1, 2, 1, 2)));
        // An added blank line changes the line count, which git diff -w also reports.
        assertFalse(whitespaceOnly("a\nb", "a\n\nb", new Range(1, 2, 1, 1)));
        // One real change in a hunk keeps the whole hunk.
        assertFalse(whitespaceOnly("x\ny", "  x\nz", new Range(0, 2, 0, 2)));
    }

    @Test
    public void hidingWhitespaceHunksKeepsTheOthers() {
        String base = "a\nb\nc\n";
        String head = "  a\nb\nC\n";
        String[] baseLines = base.split("\n", -1);
        String[] headLines = head.split("\n", -1);
        List<Range> ranges = List.of(new Range(0, 1, 0, 1), new Range(2, 3, 2, 3));
        assertEquals("  a\nb\nc\n", AuthorFilteredRevision.applyHidden(base, head, ranges,
                r -> !WhitespaceFilteredRevision.isWhitespaceOnly(r, baseLines, headLines)));
    }

    @Test
    public void numstatListsPathsWithChangedLines() {
        String numstat = "3\t1\tsrc/A.java\u0000"
                + "0\t0\tscript.sh\u0000"        // mode change only
                + "-\t-\timage.png\u0000"        // binary
                + "1\t1\tpath with\ttab.txt\u0000\n";
        assertEquals(Set.of("src/A.java", "image.png", "path with\ttab.txt"), GitUtil.changedLinePaths(numstat));
        assertEquals(Set.of(), GitUtil.changedLinePaths(""));
    }
}
