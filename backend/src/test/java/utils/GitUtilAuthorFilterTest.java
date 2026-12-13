package utils;

import org.junit.Test;

import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class GitUtilAuthorFilterTest {

    /** Mirrors {@code git log --no-merges --no-renames -z --name-only --format=%x01%ae%x02%an}. */
    private static final String LOG = String.join("\u0000",
            "\u0001Alice@Example.com\u0002Alice",
            "\nsrc/A.java", "src/Shared.java", "",
            "\u0001bob@example.com\u0002Bob",
            "\nsrc/B.java", "src/Shared.java", "src/Old.java", "",
            "\u0001alice@example.com\u0002Alice",
            "\nsrc/C.java", "");

    private static final GitUtil.AuthorActivity ACTIVITY = GitUtil.parseAuthorActivity(LOG);

    private static boolean focus(List<String> authors, String... paths) {
        return GitUtil.keepsChange(ACTIVITY, authors, false, List.of(paths));
    }

    private static boolean exclude(List<String> authors, String... paths) {
        return GitUtil.keepsChange(ACTIVITY, authors, true, List.of(paths));
    }

    @Test
    public void indexesAuthorsByPathWithLowerCasedEmails() {
        assertEquals(List.of("alice@example.com", "bob@example.com"), List.copyOf(ACTIVITY.names().keySet()));
        assertEquals("Alice", ACTIVITY.names().get("alice@example.com"));
        assertEquals(Set.of("alice@example.com"), ACTIVITY.authorsByPath().get("src/C.java"));
        assertEquals(Set.of("alice@example.com", "bob@example.com"), ACTIVITY.authorsByPath().get("src/Shared.java"));
    }

    @Test
    public void listsAuthorsSortedByName() {
        assertEquals(List.of(new GitUtil.Author("alice@example.com", "Alice"), new GitUtil.Author("bob@example.com", "Bob")),
                     GitUtil.listAuthors(ACTIVITY));
    }

    @Test
    public void focusKeepsFilesTouchedBySelectedAuthors() {
        assertTrue(focus(List.of("BOB@example.com"), "src/B.java"));
        assertTrue(focus(List.of("bob@example.com"), "src/Shared.java"));
        assertFalse(focus(List.of("bob@example.com"), "src/A.java"));
    }

    @Test
    public void focusHidesFilesNoCommitInRangeTouched() {
        assertFalse(focus(List.of("bob@example.com"), "README.md"));
    }

    @Test
    public void excludeHidesOnlyFilesTouchedSolelyBySelectedAuthors() {
        assertFalse(exclude(List.of("bob@example.com"), "src/B.java"));
        // Alice touched Shared.java too.
        assertTrue(exclude(List.of("bob@example.com"), "src/Shared.java"));
        assertTrue(exclude(List.of("bob@example.com"), "src/A.java"));
        assertFalse(exclude(List.of("bob@example.com", "alice@example.com"), "src/Shared.java"));
    }

    @Test
    public void excludeKeepsFilesNoCommitInRangeTouched() {
        // e.g. a file changed on the base side of a non-range scope: no selected author is responsible.
        assertTrue(exclude(List.of("bob@example.com"), "README.md"));
    }

    @Test
    public void renameCountsAuthorsOfBothPaths() {
        assertTrue(focus(List.of("bob@example.com"), "src/Old.java", "src/New.java"));
        assertFalse(exclude(List.of("bob@example.com"), "src/Old.java", "src/New.java"));
    }

    @Test
    public void parsesCombinedMergeOutput() {
        /* Real "git log -c" output: a merge header is followed by an empty token instead of a
         * newline, and a merge that only took one side of each file lists no paths at all. */
        String log = String.join("\u0000",
                "\u0001bob@x\u0002Bob", "", "conflict.txt", "evil.txt",
                "\u0001carol@x\u0002Carol", "",
                "\u0001alice@x\u0002Alice", "\nconflict.txt", "");
        GitUtil.AuthorActivity activity = GitUtil.parseAuthorActivity(log);
        assertEquals(Set.of("bob@x", "alice@x"), activity.authorsByPath().get("conflict.txt"));
        assertEquals(Set.of("bob@x"), activity.authorsByPath().get("evil.txt"));
        assertEquals(List.of("bob@x", "carol@x", "alice@x"), List.copyOf(activity.names().keySet()));
    }

    @Test
    public void creditsMergesOnlyWithFilesTheirDenseCombinedDiffShows() {
        /* "git log --merges --cc" output: a merge that merged its files cleanly shows no diff at all,
         * so only the merge that resolved resolved.txt is credited. */
        String log = String.join("\n",
                "\u0001clean@x\u0002Clean", "",
                "\u0001Resolver@x\u0002Resolver", "",
                "diff --cc resolved.txt", "index 1,2..3", "--- a/resolved.txt", "+++ b/resolved.txt",
                "@@@ -1,1 -1,1 +1,1 @@@", "- ours", " -theirs", "++both",
                // A conflict resolved by keeping each side's lines: nothing differs from both parents.
                "diff --cc picked.txt", "--- a/picked.txt", "+++ b/picked.txt",
                "@@@ -1,3 -1,3 +1,3 @@@", "  same", "- old ours", "+ new theirs", " -old theirs", " +new ours", "");
        GitUtil.AuthorActivity activity = GitUtil.parseAuthorActivity("");
        GitUtil.addMergeResolutions(activity, log);
        assertEquals(Set.of("resolver@x"), activity.authorsByPath().get("resolved.txt"));
        assertEquals(1, activity.authorsByPath().size());
        assertEquals(List.of("clean@x", "resolver@x"), List.copyOf(activity.names().keySet()));
    }

    @Test
    public void emptyLogYieldsNoAuthors() {
        assertEquals(0, GitUtil.parseAuthorActivity("").names().size());
    }
}
