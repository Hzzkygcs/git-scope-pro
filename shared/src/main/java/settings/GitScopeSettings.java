package settings;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;
import com.intellij.util.xmlb.XmlSerializerUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Application-level settings for Git Scope plugin.
 * Settings are persisted across IDE restarts.
 */
@State(
    name = "GitScopeSettings",
    storages = @Storage("gitScopeSettings.xml")
)
public class GitScopeSettings implements PersistentStateComponent<GitScopeSettings> {
    
    /**
     * If true, plugin gutter markers render separately to the right of line numbers.
     * If false, plugin gutter markers render merged with IDE gutters (further right).
     * Default: false (merged with IDE gutter markers)
     */
    public boolean separateGutterRendering = false;

    /**
     * If true, Git Scope gutter markers are painted at {@link #gutterMarkerOpacity} so they stand
     * back from the IDE's own change markers. Applies in both merged and separate rendering.
     * Default: false
     */
    public boolean fadeGutterMarkers = false;

    /**
     * Opacity in percent of faded gutter markers, between {@link #MIN_GUTTER_MARKER_OPACITY} and
     * {@link #MAX_GUTTER_MARKER_OPACITY}. Only used when {@link #fadeGutterMarkers} is enabled.
     */
    public int gutterMarkerOpacity = 60;

    public static final int MIN_GUTTER_MARKER_OPACITY = 20;
    public static final int MAX_GUTTER_MARKER_OPACITY = 80;

    /**
     * If true, editor tab colors reflect the active Git Scope diff (scope vs. base branch).
     * If false, the IDE's default tab coloring (diff from HEAD) is used.
     * Default: true (scope-based tab colors)
     */
    public boolean scopeFileColors = true;

    /**
     * Initial value of the "Show Untracked Files" toggle (Git Scope window toolbar) for a
     * project opened for the first time. Already-open projects keep their own toggle state;
     * changing this has no effect on them.
     * Default: false
     */
    public boolean showUntrackedFiles = false;

    /**
     * Initial value of the "Show Deleted Files" toggle (Git Scope window toolbar) for a
     * project opened for the first time. Already-open projects keep their own toggle state;
     * changing this has no effect on them.
     * Default: false
     */
    public boolean showDeletedFiles = false;

    /** If true, change navigation skips the reviewed files that "Hide Reviewed Files" removes from the tree. */
    public boolean navigationSkipsHiddenFiles = true;

    /**
     * If true, a click on a file in the Git Scope tree opens its diff, and opening the file itself
     * is left to the "Open File from Git Scope" action (bind it in Keymap).
     * Default: false (click opens the file, Cmd+D opens the diff)
     */
    public boolean clickOpensDiff = false;

    /** How the author filter credits files changed by merge commits. */
    public enum AuthorMergeMode {
        /** Merge commits credit nothing; only regular commits count. */
        IGNORE("Ignore merge commits", "--no-merges"),
        /**
         * A merge credits only its conflict resolutions and edits made in the merge: what its dense
         * combined diff ({@code --cc}) shows. A file both sides changed but git merged cleanly is not one.
         */
        CONFLICT_RESOLUTIONS("Credit conflict resolutions and edits made in the merge", "--cc"),
        /** A merge credits everything it brought into the branch, i.e. its diff against the first parent. */
        FIRST_PARENT("Credit everything the merge brought in (first-parent diff)", "--diff-merges=first-parent");

        private final String label;
        private final String gitLogOption;

        AuthorMergeMode(String label, String gitLogOption) {
            this.label = label;
            this.gitLogOption = gitLogOption;
        }

        /** The {@code git log} option that makes merge commits show the diff this mode credits. */
        public String gitLogOption() {
            return gitLogOption;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    /**
     * How merge commits count towards the author filter. Default: credit the merger with conflict
     * resolutions and edits made in the merge, but not with what the merge brought in.
     */
    public AuthorMergeMode authorMergeMode = AuthorMergeMode.CONFLICT_RESOLUTIONS;

    public static GitScopeSettings getInstance() {
        return ApplicationManager.getApplication().getService(GitScopeSettings.class);
    }

    @Nullable
    @Override
    public GitScopeSettings getState() {
        return this;
    }

    @Override
    public void loadState(@NotNull GitScopeSettings state) {
        XmlSerializerUtil.copyBean(state, this);
    }

    // Getters and setters
    public boolean isSeparateGutterRendering() {
        return separateGutterRendering;
    }

    public void setSeparateGutterRendering(boolean separateGutterRendering) {
        this.separateGutterRendering = separateGutterRendering;
    }

    public boolean isFadeGutterMarkers() {
        return fadeGutterMarkers;
    }

    public void setFadeGutterMarkers(boolean fadeGutterMarkers) {
        this.fadeGutterMarkers = fadeGutterMarkers;
    }

    public int getGutterMarkerOpacity() {
        return gutterMarkerOpacity;
    }

    public void setGutterMarkerOpacity(int gutterMarkerOpacity) {
        this.gutterMarkerOpacity = gutterMarkerOpacity;
    }

    public boolean isScopeFileColors() {
        return scopeFileColors;
    }

    public void setScopeFileColors(boolean scopeFileColors) {
        this.scopeFileColors = scopeFileColors;
    }

    public boolean isShowUntrackedFiles() {
        return showUntrackedFiles;
    }

    public void setShowUntrackedFiles(boolean showUntrackedFiles) {
        this.showUntrackedFiles = showUntrackedFiles;
    }

    public boolean isShowDeletedFiles() {
        return showDeletedFiles;
    }

    public void setShowDeletedFiles(boolean showDeletedFiles) {
        this.showDeletedFiles = showDeletedFiles;
    }

    public boolean isClickOpensDiff() {
        return clickOpensDiff;
    }

    public void setClickOpensDiff(boolean clickOpensDiff) {
        this.clickOpensDiff = clickOpensDiff;
    }

    @NotNull
    public AuthorMergeMode getAuthorMergeMode() {
        return authorMergeMode == null ? AuthorMergeMode.CONFLICT_RESOLUTIONS : authorMergeMode;
    }

    public void setAuthorMergeMode(AuthorMergeMode authorMergeMode) {
        this.authorMergeMode = authorMergeMode;
    }

    public boolean isNavigationSkipsHiddenFiles() {
        return navigationSkipsHiddenFiles;
    }

    public void setNavigationSkipsHiddenFiles(boolean navigationSkipsHiddenFiles) {
        this.navigationSkipsHiddenFiles = navigationSkipsHiddenFiles;
    }
}
