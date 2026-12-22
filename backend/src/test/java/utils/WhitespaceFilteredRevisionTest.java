package utils;

import implementation.gutter.Range;
import org.junit.Test;

import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;

public class WhitespaceFilteredRevisionTest {

    /** {@code changes} are what a whole-file diff ignoring whitespace reports. */
    private static String align(String base, String head, Range... changes) {
        return WhitespaceFilteredRevision.alignToHead(base, head, List.of(changes));
    }

    @Test
    public void hidesIndentationAndInnerSpacingChanges() {
        assertEquals("a\n    if(x)  {\t\n", align("a\nif (x) {\n", "a\n    if(x)  {\t\n"));
    }

    @Test
    public void keepsRealChangesAndBlankLineInsertions() {
        assertEquals("  a\nb\n", align("a\nb\n", "  a\nc\n", new Range(1, 2, 1, 2)));
        // An added blank line is a change, as in git diff -w.
        assertEquals("a\nb", align("a\nb", "a\n\nb", new Range(1, 2, 1, 1)));
    }

    @Test
    public void hidesCodeMovedIntoANewFunction() {
        // The plain diff pairs "if (n > 0) {" with itself; ignoring whitespace pairs the moved body instead.
        String base = "if (n > 0) {\n\t\tdata := m{\n\t\t\t\"data\": d,\n\t\t}\n\tsend(data)\n}";
        String head = "if (n > 0) {\n\tflush()\n}\nfunc flush() {\n\tdata := m{\n\t\t\"data\": d,\n\t}\n\tsend(data)\n}";
        String narrowed = align(base, head, new Range(1, 4, 1, 1));
        // The moved lines now match HEAD, and the base keeps its line count.
        assertEquals("if (n > 0) {\n\tdata := m{\n\t\t\"data\": d,\n\t}\n\tsend(data)\n}", narrowed);
    }

    @Test
    public void keepsBaseWhenChangesDoNotFitTheTexts() {
        // Too few lines between changes, or lines that are not equal but for whitespace.
        assertEquals("a\nb", align("a\nb", "a\nb\nc"));
        assertEquals("a\nb", align("a\nb", "a\nc"));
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
