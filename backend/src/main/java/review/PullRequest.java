package review;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * @param sourceRepo full name of the repository holding the source branch; null when a fork was deleted
 * @param headHash   (possibly abbreviated) hash of the pull request's last commit
 * @param targetHash (possibly abbreviated) hash of the target branch's commit it is compared with
 * @param mergeHash  (possibly abbreviated) hash of the commit that merged it; null until then
 */
public record PullRequest(@NotNull PrLink link, @NotNull String title, @NotNull String state,
                          @Nullable String sourceRepo, @NotNull String sourceBranch,
                          @NotNull String targetBranch, @NotNull String headHash,
                          @NotNull String targetHash, @Nullable String mergeHash) {

    public boolean isOpen() {
        return "OPEN".equalsIgnoreCase(state);
    }

    public boolean isFromFork() {
        return !link.fullName().equalsIgnoreCase(sourceRepo);
    }
}
