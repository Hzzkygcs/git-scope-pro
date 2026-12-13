package utils;

import implementation.gutter.Range;
import org.junit.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;

public class AuthorFilteredRevisionTest {

    private static final String A = "a".repeat(40);
    private static final String B = "b".repeat(40);
    private static final String M = "c".repeat(40);

    /** Mirrors {@code git blame --porcelain base..HEAD}: commit details only on a commit's first line. */
    private static final String BLAME = String.join("\n",
            A + " 1 1 1", "author Old", "author-mail <old@example.com>", "boundary", "filename f", "\tline1",
            B + " 2 2 2", "author Bob", "author-mail <Bob@Example.com>", "filename f", "\tline2",
            B + " 3 3", "\tline3",
            M + " 4 4 1", "author Merger", "author-mail <merger@example.com>", "filename f", "\tline4",
            "");

    @Test
    public void parsesLineAuthorsSkippingBoundaryAndUncreditedCommits() {
        assertEquals(Arrays.asList(null, "bob@example.com", "bob@example.com", "merger@example.com"),
                GitUtil.parseLineAuthors(BLAME, Set.of()));
        assertEquals(Arrays.asList(null, "bob@example.com", "bob@example.com", null),
                GitUtil.parseLineAuthors(BLAME, Set.of(M)));
    }

    @Test
    public void rebuildsBaseWithHiddenHunksApplied() {
        String base = "1\n2\n3\n4\n5\n";
        String head = "1\nTWO\n3\n4\nFIVE\nSIX\n";
        Range two = new Range(1, 2, 1, 2);
        Range five = new Range(4, 6, 4, 5);
        List<Range> ranges = List.of(two, five);

        assertEquals(base, AuthorFilteredRevision.applyHidden(base, head, ranges, r -> true));
        assertEquals(head, AuthorFilteredRevision.applyHidden(base, head, ranges, r -> false));
        // Hiding the first hunk leaves only the second one to differ from HEAD.
        assertEquals("1\nTWO\n3\n4\n5\n", AuthorFilteredRevision.applyHidden(base, head, ranges, r -> r == five));
    }

    @Test
    public void hidesPureInsertionsAndKeepsLinesAround() {
        String base = "1\n2";
        String head = "1\nnew\n2";
        Range insert = new Range(1, 2, 1, 1);
        assertEquals(head, AuthorFilteredRevision.applyHidden(base, head, List.of(insert), r -> false));
    }

    @Test
    public void appliesTheFileRuleToHunkAuthors() {
        List<String> selected = List.of("bob@example.com");
        assertEquals(true, GitUtil.keepsAuthors(Set.of("bob@example.com", "x@example.com"), selected, false));
        assertEquals(false, GitUtil.keepsAuthors(Set.of(), selected, false));
        assertEquals(false, GitUtil.keepsAuthors(Set.of("bob@example.com"), selected, true));
        assertEquals(true, GitUtil.keepsAuthors(Set.of(), selected, true));
    }
}
