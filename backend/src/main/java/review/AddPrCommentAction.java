package review;

import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.DumbAwareAction;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** Comments on the caret line of a pull request diff. */
public final class AddPrCommentAction extends DumbAwareAction {

    @Override
    public void update(@NotNull AnActionEvent e) {
        e.getPresentation().setEnabledAndVisible(comments(e) != null);
    }

    @Override
    public void actionPerformed(@NotNull AnActionEvent e) {
        PrDiffComments comments = comments(e);
        Editor editor = e.getData(CommonDataKeys.EDITOR);
        if (comments != null && editor != null) comments.commentOn(editor);
    }

    private static @Nullable PrDiffComments comments(AnActionEvent e) {
        Editor editor = e.getData(CommonDataKeys.EDITOR);
        return editor == null ? null : editor.getUserData(PrDiffComments.KEY);
    }

    @Override
    public @NotNull ActionUpdateThread getActionUpdateThread() {
        return ActionUpdateThread.EDT;
    }
}
