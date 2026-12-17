package review;

import org.junit.Test;

import static org.junit.Assert.*;

public class PrLinkTest {

    @Test
    public void parsesPullRequestLinks() {
        PrLink expected = new PrLink("team", "my.repo", 12);
        assertEquals(expected, PrLink.parse("https://bitbucket.org/team/my.repo/pull-requests/12"));
        assertEquals(expected, PrLink.parse(" https://bitbucket.org/team/my.repo/pull-requests/12/a-title/diff#x \n"));
        assertEquals(expected, PrLink.parse("https://bitbucket.org/team/my.repo/pull-requests/12?w=1"));
        assertEquals(expected, PrLink.parse(expected.url()));
        assertNull(PrLink.parse(null));
        assertNull(PrLink.parse("https://bitbucket.org/team/my.repo"));
        assertNull(PrLink.parse("https://bitbucket.org.evil.com/team/my.repo/pull-requests/12"));
        assertNull(PrLink.parse("https://github.com/team/repo/pull/12"));
    }

    @Test
    public void matchesRemotesOfTheRepository() {
        for (String remote : new String[]{
                "git@bitbucket.org:team/repo.git",
                "ssh://git@ssh.bitbucket.org/team/repo.git",
                "ssh://git@altssh.bitbucket.org:443/team/repo.git",
                "https://user@bitbucket.org/Team/repo.git",
                "https://bitbucket.org/team/repo/",
                "git@bitbucket-work:team/repo.git",
                "git@ssh.bitbucket.org:team/repo.git"}) {
            assertTrue(remote, PrLink.remoteMatches(remote, "team/repo"));
        }
        assertFalse(PrLink.remoteMatches("git@bitbucket.org:team/repo2.git", "team/repo"));
        assertFalse(PrLink.remoteMatches("git@github.com:team/repo.git", "team/repo"));
        assertFalse(PrLink.remoteMatches("/local/bitbucket/team/repo", "team/repo"));
    }

    @Test
    public void reachesForksLikeTheParent() {
        assertEquals("git@bitbucket.org:me/fork.git", PrLink.siblingRemote("git@bitbucket.org:team/repo.git", "me/fork"));
        assertEquals("ssh://git@altssh.bitbucket.org:443/me/fork.git",
                PrLink.siblingRemote("ssh://git@altssh.bitbucket.org:443/team/repo.git", "me/fork"));
        assertEquals("https://user@bitbucket.org/me/fork.git",
                PrLink.siblingRemote("https://user@bitbucket.org/team/repo", "me/fork"));
    }
}
