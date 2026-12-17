package review;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** @param url web link of the comment */
public record PrComment(long id, @NotNull String author, @NotNull String createdOn, @NotNull String text,
                        @Nullable String url) {
}
