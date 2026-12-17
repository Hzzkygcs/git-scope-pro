package review;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * A comment with its replies.
 *
 * @param id     id of the first comment, which replies and resolving refer to
 * @param anchor the line commented on; null for a comment on the whole pull request
 */
public record PrThread(long id, @Nullable Anchor anchor, boolean resolved, @NotNull List<PrComment> comments) {

    /**
     * A 1-based line of a file, in the pull request's head ({@code newLine}) or in its merge base
     * ({@code oldLine}). Both are null when the commented line is gone.
     */
    public record Anchor(@NotNull String path, @Nullable Integer oldLine, @Nullable Integer newLine) {

        public boolean hasLine() {
            return oldLine != null || newLine != null;
        }
    }
}
