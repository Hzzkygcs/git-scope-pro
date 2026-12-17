package review;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.util.List;

/** The review API of a code hosting service. All methods block on the network. */
public interface PrHost {

    @NotNull PullRequest loadPullRequest(@NotNull PrLink link) throws IOException;

    /** Returns the full hash of a commit of the repository {@code fullName}. */
    @NotNull String fullHash(@NotNull String fullName, @NotNull String hash) throws IOException;

    @NotNull List<PrThread> loadThreads(@NotNull PrLink link) throws IOException;

    /** Starts a thread on a line, or on the whole pull request when {@code anchor} is null. */
    void addComment(@NotNull PrLink link, @Nullable PrThread.Anchor anchor, @NotNull String text) throws IOException;

    void reply(@NotNull PrLink link, long threadId, @NotNull String text) throws IOException;

    void setResolved(@NotNull PrLink link, long threadId, boolean resolved) throws IOException;
}
