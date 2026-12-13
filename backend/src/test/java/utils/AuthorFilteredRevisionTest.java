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

    /** Mirrors {@code git log -p --cc --format=%x01%ae%x02%an -- f}: a regular commit and a merge. */
    private static final String PATCHES = String.join("\n",
            "\u0001Fauzan@x\u0002Fauzan", "",
            "diff --git a/f b/f", "--- a/f", "+++ b/f",
            "@@ -1,3 +1,1 @@", " keep", "-\tChatbotType: mapData[15],", "-}", "+added",
            "\u0001me@x\u0002Me", "",
            "diff --cc f", "--- a/f", "+++ b/f",
            "@@@ -1,3 -1,3 +1,1 @@@", "- ours line", " -theirs line", "--gone from both", "++merged", "");

    @Test
    public void parsesWhoRemovedWhichLines() {
        var removed = GitUtil.parseRemovedLines(PATCHES);
        assertEquals(Set.of("fauzan@x"), removed.get("\tChatbotType: mapData[15],"));
        // A merge removes only what is gone from both parents; one side's lines were dropped by the other side.
        assertEquals(Set.of("me@x"), removed.get("gone from both"));
        // A lone brace says nothing about who removed it, and "--- a/f" is a header, not a line.
        assertEquals(Set.of("\tChatbotType: mapData[15],", "gone from both"), removed.keySet());
    }

    @Test
    public void attributesDeletionsToWhoeverRemovedTheLines() {
        var authorship = new GitUtil.FileAuthorship(Arrays.asList("me@x", null), GitUtil.parseRemovedLines(PATCHES));
        String[] base = {"x", "\tChatbotType: mapData[15],", "}", "y"};
        assertEquals(Set.of("fauzan@x"), AuthorFilteredRevision.hunkAuthors(new Range(1, 1, 1, 3), base, authorship));
        assertEquals(Set.of("me@x", "fauzan@x"),
                AuthorFilteredRevision.hunkAuthors(new Range(0, 1, 1, 2), base, authorship));
        assertEquals(Set.of(), AuthorFilteredRevision.hunkAuthors(new Range(1, 2, 2, 3), base, authorship));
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
