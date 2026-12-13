package toolwindow;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.Presentation;
import com.intellij.openapi.actionSystem.RightAlignedToolbarAction;
import com.intellij.openapi.actionSystem.Toggleable;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.Task;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.vcs.VcsException;
import com.intellij.ui.CheckBoxList;
import com.intellij.ui.components.JBRadioButton;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.util.ui.JBUI;
import git4idea.GitRevisionNumber;
import git4idea.repo.GitRepository;
import implementation.compare.ChangesService;
import model.AuthorFilter;
import model.MyModel;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import service.GitService;
import service.ViewService;
import settings.GitScopeSettings;
import system.Defs;
import utils.GitUtil;

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Toolbar action that filters the current tab's scope changes by commit author.
 * The filter is stored on the tab's model, so every comparison tab has its own.
 */
public class AuthorFilterAction extends DumbAwareAction implements RightAlignedToolbarAction {
    private static final Logger LOG = Defs.getLogger(AuthorFilterAction.class);

    public AuthorFilterAction() {
        super("Filter by Author…", "Show only files changed by selected authors, or hide them", AllIcons.General.User);
    }

    @Override
    public @NotNull ActionUpdateThread getActionUpdateThread() {
        return ActionUpdateThread.EDT;
    }

    @Override
    public void update(@NotNull AnActionEvent e) {
        Presentation presentation = e.getPresentation();
        MyModel model = currentModel(e.getProject());
        boolean applicable = model != null && !model.isHeadTab() && model.getName() != null;
        presentation.setEnabled(applicable);
        AuthorFilter filter = model == null ? null : model.getAuthorFilter();
        boolean active = AuthorFilter.isActive(filter);
        Toggleable.setSelected(presentation, active);
        presentation.setText(active
                ? (filter.exclude() ? "Author Filter: Hiding " : "Author Filter: Only ")
                  + filter.emails().size() + " Author(s)…"
                : "Filter by Author…");
    }

    @Override
    public void actionPerformed(@NotNull AnActionEvent e) {
        Project project = e.getProject();
        MyModel model = currentModel(project);
        if (model == null || model.isHeadTab() || model.getTargetBranchMap() == null) return;

        new Task.Backgroundable(project, "Reading commit authors", true) {
            private final Map<String, String> authors = new LinkedHashMap<>();
            private int readRepositories;
            private final List<String> failures = new ArrayList<>();

            @Override
            public void run(@NotNull ProgressIndicator indicator) {
                ChangesService changesService = project.getService(ChangesService.class);
                List<GitRepository> repositories = project.getService(GitService.class).getRepositories();
                for (GitRepository repo : repositories) {
                    indicator.checkCanceled();
                    String scopeRef = ChangesService.getBranchToCompare(model.getTargetBranchMap(), repo, repositories.size());
                    if (GitService.BRANCH_HEAD.equals(scopeRef)) continue;
                    GitRevisionNumber base = ChangesService.resolveScopeBase(repo, scopeRef);
                    if (base == null) continue;
                    try {
                        GitUtil.listAuthors(changesService.authorActivity(repo, base))
                                .forEach(a -> authors.putIfAbsent(a.email(), a.name()));
                        readRepositories++;
                    } catch (VcsException ex) {
                        // One unreadable repository must not hide the authors of the others.
                        LOG.warn("Could not read commit authors of " + repo.getRoot().getPath(), ex);
                        failures.add(repo.getRoot().getName() + ": " + ex.getMessage());
                    }
                }
            }

            @Override
            public void onSuccess() {
                if (readRepositories == 0 && !failures.isEmpty()) {
                    Messages.showErrorDialog(project, "Could not read commit authors.\n" + String.join("\n", failures),
                                             "Filter by Author");
                    return;
                }
                AuthorFilter current = model.getAuthorFilter();
                // Keep filtered authors listed even if they no longer have commits in the range.
                if (current != null) current.emails().forEach(email -> authors.putIfAbsent(email, email));
                if (authors.isEmpty()) {
                    Messages.showInfoMessage(project, "No commits found between the scope base and HEAD.",
                                             "Filter by Author");
                    return;
                }
                AuthorFilterDialog dialog = new AuthorFilterDialog(project, authors, current);
                if (dialog.showAndGet()) {
                    model.setAuthorFilter(dialog.result());
                }
            }

            @Override
            public void onThrowable(@NotNull Throwable error) {
                Messages.showErrorDialog(project, "Could not read commit authors: " + error.getMessage(),
                                         "Filter by Author");
            }
        }.queue();
    }

    @Nullable
    private static MyModel currentModel(@Nullable Project project) {
        if (project == null) return null;
        ViewService viewService = project.getService(ViewService.class);
        return viewService == null || viewService.isDisposed() ? null : viewService.getCurrent();
    }

    private static final class AuthorFilterDialog extends DialogWrapper {
        private final CheckBoxList<String> list = new CheckBoxList<>();
        private final JBRadioButton focus = new JBRadioButton("Show only files changed by selected authors");
        private final JBRadioButton hide = new JBRadioButton("Hide files changed only by selected authors");

        AuthorFilterDialog(Project project, Map<String, String> authors, @Nullable AuthorFilter current) {
            super(project);
            setTitle("Filter Changes by Author");
            authors.forEach((email, name) -> list.addItem(email, name + " <" + email + ">",
                    current != null && current.emails().contains(email)));
            ButtonGroup group = new ButtonGroup();
            group.add(focus);
            group.add(hide);
            (current != null && current.exclude() ? hide : focus).setSelected(true);
            init();
        }

        @Override
        protected @Nullable JComponent createCenterPanel() {
            JPanel modes = new JPanel(new GridLayout(0, 1));
            modes.add(focus);
            modes.add(hide);
            JLabel note = new JLabel("<html>Applies to this tab only. A shown file keeps its full diff. "
                                     + "Select no author to show every change.<br>Merge commits: "
                                     + GitScopeSettings.getInstance().getAuthorMergeMode()
                                     + " (Settings | Git Scope).</html>");
            note.setForeground(JBUI.CurrentTheme.ContextHelp.FOREGROUND);
            JPanel north = new JPanel(new BorderLayout());
            north.add(modes, BorderLayout.CENTER);
            north.add(note, BorderLayout.SOUTH);

            JPanel panel = new JPanel(new BorderLayout(0, JBUI.scale(8)));
            panel.add(north, BorderLayout.NORTH);
            JBScrollPane scroll = new JBScrollPane(list);
            scroll.setPreferredSize(JBUI.size(420, 260));
            panel.add(scroll, BorderLayout.CENTER);
            return panel;
        }

        AuthorFilter result() {
            List<String> selected = new ArrayList<>();
            for (int i = 0; i < list.getItemsCount(); i++) {
                String email = list.getItemAt(i);
                if (email != null && list.isItemSelected(email)) selected.add(email);
            }
            return new AuthorFilter(selected, hide.isSelected());
        }
    }
}
