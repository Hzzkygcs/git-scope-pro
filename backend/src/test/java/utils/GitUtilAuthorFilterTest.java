package utils;

import org.junit.Test;

import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;

public class GitUtilAuthorFilterTest {

    /** Mirrors {@code git log --no-merges --no-renames -z --name-only --format=%x01%ae%x02%an}. */
    private static final String LOG = String.join("\u0000",
            "\u0001Alice@Example.com\u0002Alice",
            "\nsrc/A.java", "src/Shared.java", "",
            "\u0001bob@example.com\u0002Bob",
            "\nsrc/B.java", "src/Shared.java", "",
            "\u0001alice@example.com\u0002Alice",
            "\nsrc/C.java", "");

    @Test
    public void groupsFilesByLowerCasedAuthorEmail() {
        GitUtil.AuthorActivity activity = GitUtil.parseAuthorActivity(LOG);
        assertEquals(List.of("alice@example.com", "bob@example.com"), List.copyOf(activity.names().keySet()));
        assertEquals("Alice", activity.names().get("alice@example.com"));
        assertEquals(Set.of("src/A.java", "src/Shared.java", "src/C.java"),
                     activity.filesByEmail().get("alice@example.com"));
        assertEquals(Set.of("src/B.java", "src/Shared.java"), activity.filesByEmail().get("bob@example.com"));
    }

    @Test
    public void focusKeepsFilesTouchedBySelectedAuthors() {
        GitUtil.AuthorActivity activity = GitUtil.parseAuthorActivity(LOG);
        assertEquals(Set.of("src/B.java", "src/Shared.java"),
                     GitUtil.filterPaths(activity, List.of("BOB@example.com"), false));
    }

    @Test
    public void excludeHidesFilesTouchedOnlyBySelectedAuthors() {
        GitUtil.AuthorActivity activity = GitUtil.parseAuthorActivity(LOG);
        // Shared.java stays: Alice touched it too.
        assertEquals(Set.of("src/A.java", "src/Shared.java", "src/C.java"),
                     GitUtil.filterPaths(activity, List.of("bob@example.com"), true));
    }

    @Test
    public void emptyLogYieldsNoAuthors() {
        assertEquals(0, GitUtil.parseAuthorActivity("").names().size());
    }
}
