package review;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.Task;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.openapi.vcs.VcsException;
import git4idea.GitRevisionNumber;
import git4idea.history.GitHistoryUtils;
import git4idea.util.GitFileUtils;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/** Pull requests opened in this project with their comments, loaded from the host on demand. */
public final class PrReviewService {

    /**
     * What is known about a pull request. {@code pr} and {@code threads} keep the last loaded
     * state while loading again or after an error.
     */
    public record Review(@Nullable PullRequest pr, @NotNull List<PrThread> threads, boolean loading,
                         @Nullable String error, boolean needsToken) {
        static final Review EMPTY = new Review(null, List.of(), false, null, false);
    }

    /** A request to the host, run in the background. */
    interface HostCall {
        void run(PrHost host) throws IOException;
    }

    private record Listener(String url, Runnable callback) {
    }

    private final Project project;
    private final PrHost host = new BitbucketCloudHost();
    private final Map<String, Review> reviews = new HashMap<>();
    private final Map<String, Integer> loads = new HashMap<>();
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    private long revealThread = -1;

    public PrReviewService(Project project) {
        this.project = project;
    }

    public synchronized @NotNull Review get(@NotNull String url) {
        return reviews.getOrDefault(url, Review.EMPTY);
    }

    /** Runs {@code callback} on the EDT after every change of the pull request's state. */
    public void addListener(@NotNull String url, @NotNull Disposable parent, @NotNull Runnable callback) {
        Listener listener = new Listener(url, callback);
        listeners.add(listener);
        Disposer.register(parent, () -> listeners.remove(listener));
    }

    /** Loads the pull request unless that already happened or failed. */
    public void ensureLoaded(@NotNull String url) {
        Review review = get(url);
        if (review.pr() == null && !review.loading() && review.error() == null) refresh(url);
    }

    public void refresh(@NotNull String url) {
        PrLink link = PrLink.parse(url);
        if (link == null) return;
        int load;
        synchronized (this) {
            load = loads.merge(url, 1, Integer::sum);
            Review old = get(url);
            reviews.put(url, new Review(old.pr(), old.threads(), true, null, false));
        }
        fireChanged(url);
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            Review loaded;
            try {
                loaded = new Review(host.loadPullRequest(link), host.loadThreads(link), false, null, false);
            } catch (IOException | RuntimeException e) {
                Review old = get(url);
                loaded = new Review(old.pr(), old.threads(), false, StringUtil.notNullize(e.getMessage(), e.toString()),
                        e instanceof BitbucketCloudHost.AuthException);
            }
            synchronized (this) {
                // A later refresh is under way: its answer is newer.
                if (loads.get(url) != load) return;
                reviews.put(url, loaded);
            }
            fireChanged(url);
        });
    }

    /** Asks for a comment on a line, or on the whole pull request when {@code anchor} is null, and posts it. */
    void compose(@NotNull String url, @NotNull String title, @Nullable PrThread.Anchor anchor) {
        compose(url, title, "", null, (text) -> host -> {
            PrLink link = PrLink.parse(url);
            if (anchor != null) requireSameHead(url, host, link);
            host.addComment(link, anchor, text);
        });
    }

    void composeReply(@NotNull String url, @NotNull PrThread thread) {
        compose(url, "Reply", "", null, text -> host -> host.reply(PrLink.parse(url), thread.id(), text));
    }

    void setResolved(@NotNull String url, @NotNull PrThread thread, boolean resolved) {
        run(url, resolved ? "Resolving comment" : "Reopening comment",
                host -> host.setResolved(PrLink.parse(url), thread.id(), resolved),
                error -> utils.Notification.warn(project, "Pull Request", StringUtil.escapeXmlEntities(error)));
    }

    private interface TextCall {
        HostCall with(String text);
    }

    private void compose(String url, String title, String initialText, @Nullable String error, TextCall call) {
        PrCommentDialog dialog = new PrCommentDialog(project, title, initialText, error);
        if (!dialog.showAndGet()) return;
        String text = dialog.getText();
        // A failed comment comes back in the dialog, so its text is not lost.
        run(url, "Posting comment", call.with(text), failure -> compose(url, title, text, failure, call));
    }

    /** Line numbers are only valid for the commit they were read from. */
    private void requireSameHead(String url, PrHost host, PrLink link) throws IOException {
        PullRequest known = get(url).pr();
        if (known == null || !known.headHash().equals(host.loadPullRequest(link).headHash())) {
            throw new IOException("The pull request has new commits. Update it with \"Check Out Latest\" first.");
        }
    }

    private void run(String url, String title, HostCall call, java.util.function.Consumer<String> onError) {
        new Task.Backgroundable(project, title, false) {
            private String error;

            @Override
            public void run(@NotNull ProgressIndicator indicator) {
                try {
                    call.run(host);
                } catch (IOException e) {
                    error = StringUtil.notNullize(e.getMessage(), e.toString());
                }
            }

            @Override
            public void onSuccess() {
                if (error == null) refresh(url);
                else onError.accept(error);
            }
        }.queue();
    }

    /**
     * Content of a file in the pull request's head ({@code newSide}) or merge base, with {@code \n}
     * line breaks. Runs git: not for the EDT.
     */
    @Nullable String content(@NotNull PullRequest pr, boolean newSide, @NotNull String path) {
        PrCheckout.Location location = PrCheckout.locate(project, pr.link());
        if (location == null) return null;
        var root = location.repo().getRoot();
        try {
            String revision = pr.headHash();
            if (!newSide) {
                GitRevisionNumber base = GitHistoryUtils.getMergeBase(project, root, location.targetRef(pr), pr.headHash());
                if (base == null) return null;
                revision = base.getRev();
            }
            byte[] bytes = GitFileUtils.getFileContent(project, root, revision, path);
            return StringUtil.convertLineSeparators(new String(bytes, StandardCharsets.UTF_8));
        } catch (VcsException e) {
            // The commit is not fetched yet, or it does not have the file.
            return null;
        }
    }

    /** Makes the next diff showing this thread scroll to it. EDT only. */
    void revealInDiff(@NotNull String url, long threadId) {
        revealThread = threadId;
        fireChanged(url);
    }

    /** Whether the thread is the one to scroll to; answers true once. EDT only. */
    boolean takeReveal(long threadId) {
        if (revealThread != threadId) return false;
        revealThread = -1;
        return true;
    }

    private void fireChanged(String url) {
        ApplicationManager.getApplication().invokeLater(() -> {
            for (Listener listener : listeners) {
                if (listener.url().equals(url)) listener.callback().run();
            }
        }, project.getDisposed());
    }
}
