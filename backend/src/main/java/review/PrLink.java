package review;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A Bitbucket Cloud pull request, identified by its web link. */
public record PrLink(@NotNull String workspace, @NotNull String repo, int id) {

    private static final Pattern BITBUCKET = Pattern.compile(
            "https?://(?:www\\.)?bitbucket\\.org/([\\w.-]+)/([\\w.-]+)/pull-requests/(\\d{1,9})(?:[/?#].*)?",
            Pattern.CASE_INSENSITIVE);

    /** scheme://[user@]host[:port]/path */
    private static final Pattern URL_REMOTE = Pattern.compile("\\w+://(?:[^/@]*@)?([^/:]+)(?::\\d+)?/(.+)");
    /** [user@]host:path */
    private static final Pattern SCP_REMOTE = Pattern.compile("(?:[^/@:]+@)?([^/:]+):(.+)");

    /** Returns the pull request {@code text} links to, or null when it is not a supported link. */
    public static @Nullable PrLink parse(@Nullable String text) {
        if (text == null) return null;
        Matcher matcher = BITBUCKET.matcher(text.trim());
        if (!matcher.matches()) return null;
        return new PrLink(matcher.group(1), matcher.group(2), Integer.parseInt(matcher.group(3)));
    }

    /** Canonical web link, also the key a pull request is stored under. */
    public @NotNull String url() {
        return "https://bitbucket.org/" + fullName() + "/pull-requests/" + id;
    }

    public @NotNull String fullName() {
        return workspace + "/" + repo;
    }

    /**
     * Whether a Git remote points to the Bitbucket repository {@code fullName}. The host only has to
     * mention Bitbucket, so ssh.bitbucket.org and aliases from the SSH config match too.
     */
    public static boolean remoteMatches(@NotNull String remoteUrl, @NotNull String fullName) {
        Matcher matcher = matchRemote(remoteUrl);
        return matcher != null
                && matcher.group(1).toLowerCase().contains("bitbucket")
                && repositoryPath(matcher.group(2)).equalsIgnoreCase(fullName);
    }

    /**
     * Returns the URL of the repository {@code fullName} reached the same way (protocol, host, user)
     * as {@code remoteUrl}, so a fork is fetched with the credentials that work for its parent.
     */
    public static @Nullable String siblingRemote(@NotNull String remoteUrl, @NotNull String fullName) {
        Matcher matcher = matchRemote(remoteUrl);
        return matcher == null ? null : remoteUrl.substring(0, matcher.start(2)) + fullName + ".git";
    }

    private static @Nullable Matcher matchRemote(String remoteUrl) {
        Matcher url = URL_REMOTE.matcher(remoteUrl);
        if (url.matches()) return url;
        Matcher scp = SCP_REMOTE.matcher(remoteUrl);
        return scp.matches() ? scp : null;
    }

    private static String repositoryPath(String path) {
        String trimmed = path.replaceAll("^/+|/+$", "");
        return trimmed.endsWith(".git") ? trimmed.substring(0, trimmed.length() - 4) : trimmed;
    }
}
