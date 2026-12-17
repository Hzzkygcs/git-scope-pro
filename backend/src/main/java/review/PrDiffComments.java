package review;

import com.intellij.diff.contents.DocumentContent;
import com.intellij.diff.requests.ContentDiffRequest;
import com.intellij.diff.tools.fragmented.UnifiedDiffViewer;
import com.intellij.diff.tools.util.base.DiffViewerBase;
import com.intellij.diff.tools.util.base.DiffViewerListener;
import com.intellij.diff.tools.util.side.OnesideTextDiffViewer;
import com.intellij.diff.tools.util.side.TwosideTextDiffViewer;
import com.intellij.diff.util.Side;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.Inlay;
import com.intellij.openapi.editor.LogicalPosition;
import com.intellij.openapi.editor.ScrollType;
import com.intellij.openapi.editor.ex.EditorEx;
import com.intellij.openapi.editor.impl.EditorEmbeddedComponentManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.util.Key;
import com.intellij.openapi.vcs.changes.Change;
import com.intellij.openapi.vcs.changes.ContentRevision;
import com.intellij.openapi.vfs.VfsUtilCore;
import com.intellij.util.ui.JBUI;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import utils.Notification;

import java.util.ArrayList;
import java.util.List;

/**
 * The comments of one file inside a diff viewer. Comments refer to lines of the pull request, the
 * diff can show other text (local edits, author filter), so lines are translated both ways.
 */
final class PrDiffComments {

    private static final com.intellij.openapi.diagnostic.Logger LOG = system.Defs.getLogger(PrDiffComments.class);
    static final Key<PrDiffComments> KEY = Key.create("GitScope.PrDiffComments");
    private static final int TEXT_WIDTH = 640;

    /** A 0-based line of one side of the diff. */
    private record Spot(Side side, int line) {
    }

    private record Placed(PrThread thread, Spot spot) {
    }

    private final Project project;
    private final PrReviewService service;
    private final String url;
    private final Change change;
    private final DiffViewerBase viewer;
    private final ContentDiffRequest request;
    private final List<Inlay<?>> inlays = new ArrayList<>();
    private int update;

    private PrDiffComments(Project project, String url, Change change, DiffViewerBase viewer, ContentDiffRequest request) {
        this.project = project;
        this.service = project.getService(PrReviewService.class);
        this.url = url;
        this.change = change;
        this.viewer = viewer;
        this.request = request;
    }

    static void install(@NotNull Project project, @NotNull String url, @NotNull Change change,
                        @NotNull DiffViewerBase viewer, @NotNull ContentDiffRequest request) {
        PrDiffComments comments = new PrDiffComments(project, url, change, viewer, request);
        for (Editor editor : comments.editors()) editor.putUserData(KEY, comments);
        comments.service.addListener(url, viewer, comments::update);
        viewer.addListener(new DiffViewerListener() {
            private boolean shown;

            @Override
            protected void onAfterRediff() {
                // The unified viewer rebuilds its text on every rediff; elsewhere inlays move along with edits.
                if (shown && !(viewer instanceof UnifiedDiffViewer)) return;
                shown = true;
                comments.update();
            }
        });
        comments.service.ensureLoaded(url);
    }

    /** Places the comments again: lines are computed in the background, inlays added on the EDT. */
    private void update() {
        if (viewer.isDisposed()) return;
        int current = ++update;
        PrReviewService.Review review = service.get(url);
        PullRequest pr = review.pr();
        if (pr == null) return;
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            List<Placed> placed = locate(pr, review.threads());
            LOG.info(url + " " + change.getAfterRevision() + ": " + placed.size() + " of " + review.threads().size()
                    + " threads placed");
            ApplicationManager.getApplication().invokeLater(() -> {
                if (current == update && !viewer.isDisposed()) show(placed);
            }, ModalityState.any(), project.getDisposed());
        });
    }

    private List<Placed> locate(PullRequest pr, List<PrThread> threads) {
        List<Placed> placed = new ArrayList<>();
        String path = path(pr, Side.RIGHT);
        String oldPath = path(pr, Side.LEFT);
        LineMap[] maps = new LineMap[2];
        boolean[] mapped = new boolean[2];
        for (PrThread thread : threads) {
            PrThread.Anchor anchor = thread.anchor();
            if (anchor == null || !anchor.hasLine()) continue;
            if (!anchor.path().equals(path) && !anchor.path().equals(oldPath)) continue;
            Side side = anchor.newLine() != null ? Side.RIGHT : Side.LEFT;
            int line = (anchor.newLine() != null ? anchor.newLine() : anchor.oldLine()) - 1;
            if (!mapped[side.getIndex()]) {
                mapped[side.getIndex()] = true;
                maps[side.getIndex()] = lineMap(pr, side);
            }
            LineMap map = maps[side.getIndex()];
            int shown = map == null ? -1 : map.toShown(line);
            if (shown >= 0) placed.add(new Placed(thread, new Spot(side, shown)));
        }
        return placed;
    }

    private void show(List<Placed> placed) {
        // The unified viewer already dropped its inlays with the old text.
        inlays.stream().filter(Inlay::isValid).forEach(Disposer::dispose);
        inlays.clear();
        for (Placed item : placed) {
            EditorEx editor = editor(item.spot().side());
            int line = editor == null ? -1 : toEditorLine(item.spot());
            if (line < 0 || line >= editor.getDocument().getLineCount()) continue;
            PrThreadPanel panel = new PrThreadPanel(service, url, item.thread(),
                    () -> Math.min(JBUI.scale(TEXT_WIDTH),
                            Math.max(JBUI.scale(240), editor.getScrollingModel().getVisibleArea().width - JBUI.scale(60))), null);
            int offset = editor.getDocument().getLineEndOffset(line);
            Inlay<?> inlay = EditorEmbeddedComponentManager.getInstance().addComponent(editor, panel,
                    new EditorEmbeddedComponentManager.Properties(EditorEmbeddedComponentManager.ResizePolicy.none(),
                            null, true, false, true, false, 0, offset));
            if (inlay == null) continue;
            inlays.add(inlay);
            if (service.takeReveal(item.thread().id())) {
                editor.getScrollingModel().scrollTo(new LogicalPosition(line, 0), ScrollType.CENTER);
            }
        }
    }

    /** Asks for a comment on the caret line of {@code editor} and posts it. */
    void commentOn(@NotNull Editor editor) {
        PullRequest pr = service.get(url).pr();
        Spot spot = spotAt(editor, editor.getCaretModel().getLogicalPosition().line);
        if (pr == null || spot == null) {
            Notification.warn(project, "Pull Request", "This line cannot be commented on: the pull request is not loaded.");
            return;
        }
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            LineMap map = lineMap(pr, spot.side());
            int line = map == null ? -1 : map.toPr(spot.line());
            String path = path(pr, Side.RIGHT);
            if (path == null) path = path(pr, Side.LEFT);
            if (line < 0 || path == null) {
                Notification.warn(project, "Pull Request",
                        "This line is not part of the pull request. It was changed locally, or the latest commits are not checked out.");
                return;
            }
            boolean right = spot.side() == Side.RIGHT;
            PrThread.Anchor anchor = new PrThread.Anchor(path, right ? null : line + 1, right ? line + 1 : null);
            String title = "Comment on " + path.substring(path.lastIndexOf('/') + 1) + ":" + (line + 1);
            ApplicationManager.getApplication().invokeLater(() -> service.compose(url, title, anchor), project.getDisposed());
        });
    }

    private @Nullable LineMap lineMap(PullRequest pr, Side side) {
        String path = path(pr, side);
        if (path == null || !(side.select(request.getContents()) instanceof DocumentContent content)) return null;
        String prText = service.content(pr, side == Side.RIGHT, path);
        Document document = content.getDocument();
        return prText == null ? null : LineMap.create(prText, document.getImmutableCharSequence());
    }

    /** Repository-relative path of the file on one side, null when the file is not there. */
    private @Nullable String path(PullRequest pr, Side side) {
        ContentRevision revision = side == Side.LEFT ? change.getBeforeRevision() : change.getAfterRevision();
        PrCheckout.Location location = PrCheckout.locate(project, pr.link());
        if (revision == null || location == null) return null;
        String root = location.repo().getRoot().getPath() + VfsUtilCore.VFS_SEPARATOR_CHAR;
        String file = revision.getFile().getPath();
        return file.startsWith(root) ? file.substring(root.length()) : null;
    }

    private List<? extends Editor> editors() {
        if (viewer instanceof TwosideTextDiffViewer two) return two.getEditors();
        if (viewer instanceof OnesideTextDiffViewer one) return one.getEditors();
        if (viewer instanceof UnifiedDiffViewer unified) return unified.getEditors();
        return List.of();
    }

    private @Nullable EditorEx editor(Side side) {
        if (viewer instanceof TwosideTextDiffViewer two) return two.getEditor(side);
        if (viewer instanceof UnifiedDiffViewer unified) return unified.getEditor();
        if (viewer instanceof OnesideTextDiffViewer one && one.getSide() == side) return one.getEditor();
        return null;
    }

    private int toEditorLine(Spot spot) {
        return viewer instanceof UnifiedDiffViewer unified
                ? unified.transferLineToOnesideStrict(spot.side(), spot.line()) : spot.line();
    }

    private @Nullable Spot spotAt(Editor editor, int line) {
        if (viewer instanceof TwosideTextDiffViewer two) {
            return new Spot(editor == two.getEditor(Side.LEFT) ? Side.LEFT : Side.RIGHT, line);
        }
        if (viewer instanceof OnesideTextDiffViewer one) return new Spot(one.getSide(), line);
        if (viewer instanceof UnifiedDiffViewer unified) {
            // Unchanged lines exist on both sides; the new one is what reviewers refer to.
            for (Side side : new Side[]{Side.RIGHT, Side.LEFT}) {
                int sideLine = unified.transferLineFromOnesideStrict(side, line);
                if (sideLine >= 0) return new Spot(side, sideLine);
            }
        }
        return null;
    }
}
