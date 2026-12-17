package toolwindow;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.vcs.changes.Change;
import com.intellij.ui.OnePixelSplitter;
import model.MyModel;
import review.PrPanel;
import toolwindow.elements.VcsTree;
import java.util.Collection;
import java.util.function.Consumer;

import javax.swing.*;
import java.awt.*;

public class ToolWindowView implements Disposable {

    private static final String BRANCH_SELECT_CARD = "branchSelect";
    private static final String CHANGES_CARD = "changes";

    private final MyModel myModel;
    private final Project project;
    private final CardLayout rootLayout = new CardLayout();
    private final JPanel rootPanel = new JPanel(rootLayout);

    private VcsTree vcsTree;
    private JPanel sceneA;
    private JPanel sceneB;
    private BranchSelectView branchSelectView;
    private PrPanel prPanel;
    private final Consumer<MyModel.field> listener = field -> render();

    public ToolWindowView(Project project, MyModel myModel) {
        this.project = project;
        this.myModel = myModel;

        myModel.addListener(listener);
        draw();
        render();
    }

    @Override
    public void dispose() {
        // Remove the listener first to prevent further updates
        myModel.removeListener(listener);

        // Dispose BranchSelectView (removes listeners from trees, checkboxes, etc.)
        if (branchSelectView != null) {
            branchSelectView.dispose();
            branchSelectView = null;
        }

        if (prPanel != null) {
            Disposer.dispose(prPanel);
            prPanel = null;
        }

        // Explicitly cleanup VcsTree first (cancels futures, disposes browsers)
        if (vcsTree != null) {
            vcsTree.cleanup();
            vcsTree = null;
        }

        // Remove all components from panels to break JNI references
        if (sceneB != null) {
            sceneB.removeAll();
            sceneB = null;
        }
        if (sceneA != null) {
            sceneA.removeAll();
            sceneA = null;
        }
        rootPanel.removeAll();
    }

    private void draw() {
        this.sceneA = getBranchSelectPanel();
        this.sceneB = getChangesPanel();
        rootPanel.add(sceneA, BRANCH_SELECT_CARD);
        rootPanel.add(sceneB, CHANGES_CARD);
    }

    private JPanel getBranchSelectPanel() {
        branchSelectView = new BranchSelectView(project);
        return branchSelectView.getRootPanel();
    }

    private JPanel getChangesPanel() {
        JPanel panel = new JPanel(new BorderLayout());

        vcsTree = new VcsTree(this.project);
        vcsTree.setLayout(new BorderLayout());

        panel.add(vcsTree);
        return panel;
    }

    /** Puts the comments of the tab's pull request below the changed files. */
    private void addPullRequestPanel(String url) {
        prPanel = new PrPanel(project, url);
        OnePixelSplitter splitter = new OnePixelSplitter(true, 0.6f);
        sceneB.removeAll();
        splitter.setFirstComponent(vcsTree);
        splitter.setSecondComponent(prPanel);
        sceneB.add(splitter);
        sceneB.revalidate();
    }

    private void render() {
        if (prPanel == null && myModel.getPullRequestUrl() != null) {
            addPullRequestPanel(myModel.getPullRequestUrl());
        }
        boolean myModelIsNew = myModel.isNew();
        boolean isHeadTab = myModel.isHeadTab();
        boolean showSceneA = myModelIsNew && !isHeadTab;
        rootLayout.show(rootPanel, showSceneA ? BRANCH_SELECT_CARD : CHANGES_CARD);
        Collection<Change> modelChanges = myModel.getChanges();
        if (modelChanges != null) {
            vcsTree.update(modelChanges);
        }
    }

    public VcsTree getVcsTree() {
        return this.vcsTree;
    }

    public JPanel getRootPanel() {
        return rootPanel;
    }

    public MyModel getModel() {
        return myModel;
    }

}
