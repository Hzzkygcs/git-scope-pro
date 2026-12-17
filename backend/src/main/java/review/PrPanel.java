package review;

import com.intellij.icons.AllIcons;
import com.intellij.ide.BrowserUtil;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.ActionToolbar;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.project.DumbAwareToggleAction;
import com.intellij.openapi.project.Project;
import com.intellij.ui.components.ActionLink;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBPanel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.panels.VerticalLayout;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.update.UiNotifyConnector;
import git4idea.repo.GitRepository;
import git4idea.repo.GitRepositoryChangeListener;
import org.jetbrains.annotations.NotNull;
import service.ChangeNavigationService;
import service.ViewService;
import utils.Notification;

import javax.swing.Icon;
import javax.swing.JPanel;
import javax.swing.ScrollPaneConstants;
import java.awt.BorderLayout;
import java.awt.event.ActionListener;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** The comments of a pull request, below the changed files of its Git Scope tab. */
public final class PrPanel extends JPanel implements Disposable {

    private final Project project;
    private final PrReviewService service;
    private final String url;
    private final JPanel list = new JBPanel<>(new VerticalLayout(JBUI.scale(6)));
    private final JBScrollPane scrollPane = new JBScrollPane(list,
            ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED, ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
    private boolean showResolved;

    public PrPanel(@NotNull Project project, @NotNull String url) {
        super(new BorderLayout());
        this.project = project;
        this.service = project.getService(PrReviewService.class);
        this.url = url;

        DefaultActionGroup actions = new DefaultActionGroup(
                action("Refresh Comments", AllIcons.Actions.Refresh, () -> service.refresh(url)),
                action("Comment on Pull Request", AllIcons.General.Add, () -> service.compose(url, "Comment on Pull Request", null)),
                action("Check Out Latest", AllIcons.Actions.CheckOut, this::checkOut),
                action("Open in Browser", AllIcons.General.Web, () -> BrowserUtil.browse(url)),
                new DumbAwareToggleAction("Show Resolved Comments", null, AllIcons.Actions.ToggleVisibility) {
                    @Override
                    public boolean isSelected(@NotNull AnActionEvent e) {
                        return showResolved;
                    }

                    @Override
                    public void setSelected(@NotNull AnActionEvent e, boolean state) {
                        showResolved = state;
                        render();
                    }

                    @Override
                    public @NotNull ActionUpdateThread getActionUpdateThread() {
                        return ActionUpdateThread.EDT;
                    }
                });
        ActionToolbar toolbar = ActionManager.getInstance().createActionToolbar("GitScope.PullRequest", actions, true);
        toolbar.setTargetComponent(this);
        add(toolbar.getComponent(), BorderLayout.NORTH);
        list.setBorder(JBUI.Borders.empty(6));
        scrollPane.setBorder(JBUI.Borders.empty());
        add(scrollPane, BorderLayout.CENTER);

        scrollPane.getViewport().addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent e) {
                // The text heights depend on the width.
                for (var thread : list.getComponents()) {
                    thread.invalidate();
                    if (thread instanceof JPanel panel) for (var child : panel.getComponents()) child.invalidate();
                }
                list.revalidate();
            }
        });
        service.addListener(url, this, this::render);
        project.getMessageBus().connect(this).subscribe(GitRepository.GIT_REPO_CHANGE,
                (GitRepositoryChangeListener) repo -> ApplicationManager.getApplication()
                        .invokeLater(this::render, project.getDisposed()));
        // Tabs restored at startup load only once they are looked at.
        UiNotifyConnector.doWhenFirstShown(this, () -> service.ensureLoaded(url));
        render();
    }

    @Override
    public void dispose() {
        list.removeAll();
    }

    private void render() {
        PrReviewService.Review review = service.get(url);
        list.removeAll();
        PullRequest pr = review.pr();
        if (pr != null) {
            JBLabel title = new JBLabel();
            title.putClientProperty("html.disable", Boolean.TRUE);
            title.setText("#" + pr.link().id() + " " + pr.title() + (pr.isOpen() ? "" : " [" + pr.state() + "]"));
            title.setToolTipText(null);
            list.add(title);
            if (!isCheckedOut(pr)) {
                list.add(new JBLabel("HEAD is not the latest commit of this pull request", AllIcons.General.Warning, JBLabel.LEADING));
                list.add(new ActionLink("Check out latest", (ActionListener) e -> checkOut()));
            }
        }
        if (review.error() != null) {
            JBLabel error = new JBLabel(AllIcons.General.Error);
            error.putClientProperty("html.disable", Boolean.TRUE);
            error.setText(review.error());
            error.setToolTipText(com.intellij.openapi.util.text.StringUtil.escapeXmlEntities(review.error()));
            list.add(error);
            if (review.needsToken()) {
                list.add(new ActionLink("Set API token...",
                        (ActionListener) e -> PrCredentialsDialog.askLater(project, null, () -> service.refresh(url))));
            }
        } else if (review.loading() && pr == null) {
            list.add(new JBLabel("Loading comments..."));
        }

        List<PrThread> threads = new ArrayList<>(review.threads());
        threads.sort(Comparator.comparing((PrThread t) -> t.anchor() == null ? "" : t.anchor().path())
                .thenComparing(PrPanel::line));
        int hidden = 0;
        for (PrThread thread : threads) {
            if (thread.resolved() && !showResolved) {
                hidden++;
                continue;
            }
            list.add(new PrThreadPanel(service, url, thread,
                    () -> scrollPane.getViewport().getWidth() - JBUI.scale(40), () -> openDiff(thread)));
        }
        if (hidden > 0) list.add(new JBLabel(hidden + " resolved hidden"));
        else if (pr != null && threads.isEmpty()) list.add(new JBLabel("No comments"));
        list.revalidate();
        list.repaint();
    }

    private static int line(PrThread thread) {
        PrThread.Anchor anchor = thread.anchor();
        if (anchor == null) return 0;
        return anchor.newLine() != null ? anchor.newLine() : anchor.oldLine() != null ? anchor.oldLine() : 0;
    }

    /** Whether the diff of the tab, which always ends at HEAD, shows this pull request. */
    private boolean isCheckedOut(PullRequest pr) {
        PrCheckout.Location location = PrCheckout.locate(project, pr.link());
        String head = location == null ? null : location.repo().getCurrentRevision();
        return head != null && head.startsWith(pr.headHash());
    }

    private void openDiff(PrThread thread) {
        PrLink link = PrLink.parse(url);
        PrCheckout.Location location = link == null ? null : PrCheckout.locate(project, link);
        if (thread.anchor() == null || location == null) return;
        String path = location.repo().getRoot().getPath() + "/" + thread.anchor().path();
        var changes = project.getService(ViewService.class).getCurrentScopeChangesMap();
        // A file without a change would make the navigation show the last visited one instead.
        if (changes == null || !changes.containsKey(path) || !new java.io.File(path).exists()) {
            Notification.info(project, "Pull Request", "This file has no diff to jump to. Deleted files open from the tree.");
            return;
        }
        project.getService(ChangeNavigationService.class).showDiff(path, true);
        if (thread.anchor().hasLine()) service.revealInDiff(url, thread.id());
    }

    private void checkOut() {
        PrLink link = PrLink.parse(url);
        if (link != null) PrCheckout.open(project, link);
    }

    private static DumbAwareAction action(String text, Icon icon, Runnable run) {
        return DumbAwareAction.create(text, icon, e -> run.run());
    }
}
