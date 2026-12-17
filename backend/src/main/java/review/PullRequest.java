package review;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * @param sourceRepo full name of the repository holding the source branch; null when a fork was deleted
 * @param headHash   (possibly abbreviated) hash of the source branch's last commit
 */
public record PullRequest(@NotNull PrLink link, @NotNull String title, @NotNull String state,
                          @Nullable String sourceRepo, @NotNull String sourceBranch,
                          @NotNull String targetBranch, @NotNull String headHash) {

    public boolean isOpen() {
        return "OPEN".equalsIgnoreCase(state);
    }

    public boolean isFromFork() {
        return !link.fullName().equalsIgnoreCase(sourceRepo);
    }
}
