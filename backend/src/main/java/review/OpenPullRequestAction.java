package review;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.ide.CopyPasteManager;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.InputValidatorEx;
import com.intellij.openapi.ui.Messages;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.awt.datatransfer.DataFlavor;

/** Asks for a pull request link and opens it as a Git Scope tab. */
public final class OpenPullRequestAction extends DumbAwareAction {

    public OpenPullRequestAction() {
        super("Open Pull Request...", "Check out a pull request and review it in Git Scope", AllIcons.Vcs.Branch);
    }

    @Override
    public void update(@NotNull AnActionEvent e) {
        e.getPresentation().setEnabled(e.getProject() != null);
    }

    @Override
    public void actionPerformed(@NotNull AnActionEvent e) {
        Project project = e.getProject();
        if (project == null) return;
        String clipboard = CopyPasteManager.getInstance().getContents(DataFlavor.stringFlavor);
        String suggestion = PrLink.parse(clipboard) == null ? "" : clipboard.trim();
        String input = Messages.showInputDialog(project, "Bitbucket pull request link:", "Open Pull Request", null,
                suggestion, new InputValidatorEx() {
                    @Override
                    public boolean checkInput(String text) {
                        return PrLink.parse(text) != null;
                    }

                    @Override
                    public boolean canClose(String text) {
                        return checkInput(text);
                    }

                    @Override
                    public @Nullable String getErrorText(String text) {
                        return text.isBlank() || PrLink.parse(text) != null ? null
                                : "Expected https://bitbucket.org/<workspace>/<repository>/pull-requests/<number>";
                    }
                });
        PrLink link = PrLink.parse(input);
        if (link != null) PrCheckout.open(project, link);
    }

    @Override
    public @NotNull ActionUpdateThread getActionUpdateThread() {
        return ActionUpdateThread.BGT;
    }
}
