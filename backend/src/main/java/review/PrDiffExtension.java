package review;

import com.intellij.diff.DiffContext;
import com.intellij.diff.DiffExtension;
import com.intellij.diff.FrameDiffTool;
import com.intellij.diff.requests.ContentDiffRequest;
import com.intellij.diff.requests.DiffRequest;
import com.intellij.diff.tools.util.base.DiffViewerBase;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vcs.changes.Change;
import org.jetbrains.annotations.NotNull;
import utils.ScopeDiff;

/** Shows the pull request's comments in diffs opened from a pull request tab. */
public final class PrDiffExtension extends DiffExtension {

    @Override
    public void onViewerCreated(@NotNull FrameDiffTool.DiffViewer viewer, @NotNull DiffContext context,
                                @NotNull DiffRequest request) {
        Project project = context.getProject();
        String url = request.getUserData(ScopeDiff.PR_URL);
        Change change = request.getUserData(ScopeDiff.CHANGE);
        if (project == null || url == null || change == null) return;
        if (viewer instanceof DiffViewerBase base && request instanceof ContentDiffRequest content
                && content.getContents().size() == 2) {
            PrDiffComments.install(project, url, change, base, content);
        }
    }
}
