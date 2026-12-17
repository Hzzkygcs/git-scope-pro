package review;

import com.intellij.dvcs.DvcsUtil;
import com.intellij.openapi.application.AccessToken;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.Task;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.openapi.vcs.VcsException;
import com.intellij.openapi.vfs.VfsUtil;
import git4idea.commands.Git;
import git4idea.commands.GitCommand;
import git4idea.commands.GitCommandResult;
import git4idea.commands.GitLineHandler;
import git4idea.repo.GitRemote;
import git4idea.repo.GitRepository;
import git4idea.repo.GitRepositoryManager;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import service.ViewService;
import system.Defs;
import utils.Notification;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Opens a pull request: fetches its commits, checks out its last one (detached) and opens a Git Scope
 * tab comparing it with the commit it started from. Working on commits instead of branches keeps the
 * diff the pull request's own, however far its branches have moved on since.
 *
 * <p>Local branches are never touched and nothing is stashed.
 */
public final class PrCheckout extends Task.Backgroundable {

    private static final Logger LOG = Defs.getLogger(PrCheckout.class);
    private static final String TITLE = "Open Pull Request";

    /** A repository of the project with its remote that a pull request belongs to. */
    record Location(GitRepository repo, GitRemote remote, String remoteUrl) {
    }

    private final Project project;
    private final PrLink link;
    private final List<String> warnings = new ArrayList<>();
    private @Nullable String lastFetchError;

    private PrCheckout(Project project, PrLink link) {
        super(project, "Opening pull request #" + link.id(), true);
        this.project = project;
        this.link = link;
    }

    /** Opens the pull request in the background. */
    public static void open(@NotNull Project project, @NotNull PrLink link) {
        FileDocumentManager.getInstance().saveAllDocuments();
        new PrCheckout(project, link).queue();
    }

    @Override
    public void run(@NotNull ProgressIndicator indicator) {
        try {
            checkout(indicator);
        } catch (ProcessCanceledException e) {
            throw e;
        } catch (BitbucketCloudHost.AuthException e) {
            PrCredentialsDialog.askLater(project, e.getMessage(), () -> open(project, link));
        } catch (IOException | VcsException e) {
            LOG.info("Could not open pull request", e);
            Notification.warn(project, TITLE, StringUtil.escapeXmlEntities(StringUtil.notNullize(e.getMessage())));
        }
    }

    private void checkout(ProgressIndicator indicator) throws IOException, VcsException {
        Location location = locate(project, link);
        LOG.info("Opening " + link.url() + " in project " + project.getName() + ", remotes: " + describeRemotes()
                + ", matched: " + (location == null ? "none" : location.remote().getName() + " " + location.remoteUrl()));
        if (location == null) {
            throw new IOException("No Git repository of project \"" + project.getName() + "\" has a remote for "
                    + link.fullName() + ". Open the project that contains it. Remotes seen: " + describeRemotes());
        }
        GitRepository repo = location.repo();

        indicator.setText("Reading pull request");
        PullRequest pr = new BitbucketCloudHost().loadPullRequest(link);
        LOG.info("Pull request " + pr.state() + ": " + pr.sourceRepo() + ":" + pr.sourceBranch() + " ("
                + pr.headHash() + ") -> " + pr.targetBranch() + " (" + pr.targetHash() + "), merged as "
                + pr.mergeHash() + ", fork: " + pr.isFromFork());

        indicator.setText("Fetching commits");
        String head = fetchCommits(location, pr);
        String base = baseCommit(repo, pr);
        if (base == null) throw new IOException("The two sides of this pull request have no common commit");
        if (base.equals(head)) {
            warnings.add("The target branch already contains this pull request, so its diff is empty.");
        }
        // Nothing else may refer to these commits once the branches are gone, and git would drop them.
        String pin = "refs/git-scope/pull/" + link.id();
        git(repo, GitCommand.UPDATE_REF, pin + "/head", head);
        git(repo, GitCommand.UPDATE_REF, pin + "/base", base);

        indicator.setText("Checking out " + pr.headHash());
        checkoutCommit(repo, head);

        ApplicationManager.getApplication().invokeLater(() -> {
            project.getService(ViewService.class).openPullRequestTab(repo, link.url(), "PR #" + link.id(), base);
            project.getService(PrReviewService.class).refresh(link.url());
        }, project.getDisposed());
        if (!warnings.isEmpty()) {
            Notification.warn(project, TITLE, StringUtil.escapeXmlEntities(String.join("\n", warnings)).replace("\n", "<br>"));
        }
    }

    /**
     * Makes the commits of both sides available and returns the full hash of the head. Branches are
     * fetched first because any server allows that; commits no branch leads to anymore (deleted or
     * force-pushed) are then asked for by hash.
     */
    private String fetchCommits(Location location, PullRequest pr) throws IOException, VcsException {
        GitRepository repo = location.repo();
        String remote = location.remote().getName();
        if (resolve(repo, pr.targetHash()) == null || pr.mergeHash() != null && resolve(repo, pr.mergeHash()) == null) {
            tryFetch(repo, location.remoteUrl(), remote, "refs/heads/" + pr.targetBranch());
        }
        fetchByHash(location, remote, location.remoteUrl(), link.fullName(), pr.targetHash());

        // The address of a deleted fork is unknown; its commits may still be in the target repository.
        String forkUrl = pr.isFromFork() && pr.sourceRepo() != null
                ? PrLink.siblingRemote(location.remoteUrl(), pr.sourceRepo()) : null;
        String url = forkUrl == null ? location.remoteUrl() : forkUrl;
        String from = forkUrl == null ? remote : forkUrl;
        if (resolve(repo, pr.headHash()) == null && (forkUrl != null || !pr.isFromFork())) {
            tryFetch(repo, url, from, "refs/heads/" + pr.sourceBranch());
        }
        return fetchByHash(location, from, url, forkUrl == null ? link.fullName() : pr.sourceRepo(), pr.headHash());
    }

    private String fetchByHash(Location location, String from, String url, String fullName, String hash)
            throws IOException, VcsException {
        String commit = resolve(location.repo(), hash);
        if (commit != null) return commit;
        // Servers only accept full hashes.
        tryFetch(location.repo(), url, from, new BitbucketCloudHost().fullHash(fullName, hash));
        commit = resolve(location.repo(), hash);
        if (commit == null) {
            throw new VcsException("Commit " + hash + " could not be fetched"
                    + (lastFetchError == null ? "" : ": " + lastFetchError));
        }
        return commit;
    }

    /** Fetches without creating a local ref. A failure only matters if the commit is still missing afterwards. */
    private void tryFetch(GitRepository repo, String url, String from, String what) {
        GitLineHandler handler = handler(repo, GitCommand.FETCH, "--no-tags", from, what);
        // Lets the IDE answer the login prompt of this address.
        handler.setUrl(url);
        LOG.info(handler.printableCommandLine());
        GitCommandResult result = Git.getInstance().runCommand(handler);
        lastFetchError = result.success() ? null : result.getErrorOutputAsJoinedString();
        if (lastFetchError != null) LOG.info("Fetch failed: " + lastFetchError);
    }

    /**
     * Returns the commit the pull request's changes start from, or null when its commits are not
     * available. Runs git: not for the EDT.
     */
    static @Nullable String baseCommit(@NotNull GitRepository repo, @NotNull PullRequest pr) {
        String base = mergeBase(repo, pr.targetHash(), pr.headHash());
        if (base == null || pr.mergeHash() == null || !base.equals(resolve(repo, pr.headHash()))) return base;
        // The target commit was read after the merge: look from right before it.
        String beforeMerge = mergeBase(repo, pr.mergeHash() + "^1", pr.headHash());
        return beforeMerge == null ? base : beforeMerge;
    }

    private static @Nullable String mergeBase(GitRepository repo, String one, String other) {
        return output(repo, GitCommand.MERGE_BASE, one, other);
    }

    /** Full hash of a commit, or null when the repository does not have it. */
    private static @Nullable String resolve(GitRepository repo, String hash) {
        return output(repo, GitCommand.REV_PARSE, "--verify", "--quiet", hash + "^{commit}");
    }

    private static @Nullable String output(GitRepository repo, GitCommand command, String... parameters) {
        GitLineHandler handler = handler(repo, command, parameters);
        handler.setSilent(true);
        GitCommandResult result = Git.getInstance().runCommand(handler);
        String output = result.getOutputAsJoinedString().trim();
        return result.success() && !output.isEmpty() ? output : null;
    }

    private void checkoutCommit(GitRepository repo, String commit) throws VcsException {
        if (commit.equals(resolve(repo, "HEAD"))) return;
        // Commits made on a detached HEAD are on no branch, and switching away would lose them.
        if (output(repo, GitCommand.REV_LIST, "--max-count=1", "HEAD", "--not", "--branches", "--tags", "--remotes",
                "--glob=refs/git-scope") != null) {
            throw new VcsException("You have commits that are on no branch. Create a branch for them first, "
                    + "or they would be lost.");
        }
        confirmLocalChanges(repo, "commit " + commit.substring(0, 12));
        try (AccessToken ignored = DvcsUtil.workingTreeChangeStarted(project, "Check Out Pull Request")) {
            git(repo, GitCommand.CHECKOUT, "--detach", commit);
        } finally {
            repo.update();
            VfsUtil.markDirtyAndRefresh(true, true, false, repo.getRoot());
        }
    }

    /** Asks before switching branches with uncommitted changes; cancels the task when declined. */
    private void confirmLocalChanges(GitRepository repo, String destination) throws VcsException {
        if (git(repo, GitCommand.STATUS, "--porcelain", "--untracked-files=no").isBlank()) return;
        boolean[] proceed = {false};
        ApplicationManager.getApplication().invokeAndWait(() -> proceed[0] = Messages.showYesNoDialog(project,
                "You have uncommitted changes. Commit or stash them first to review the pull request on its own.\n\n"
                        + "If you continue, Git carries the changes over to " + destination
                        + " and stops when they would be overwritten. Nothing is stashed.",
                "Uncommitted Changes", "Check Out Anyway", "Cancel", Messages.getWarningIcon()) == Messages.YES);
        if (!proceed[0]) throw new ProcessCanceledException();
    }

    private String git(GitRepository repo, GitCommand command, String... parameters) throws VcsException {
        return Git.getInstance().runCommand(handler(repo, command, parameters)).getOutputOrThrow();
    }

    private static GitLineHandler handler(GitRepository repo, GitCommand command, String... parameters) {
        GitLineHandler handler = new GitLineHandler(repo.getProject(), repo.getRoot(), command);
        handler.addParameters(parameters);
        return handler;
    }

    private String describeRemotes() {
        List<String> urls = new ArrayList<>();
        for (GitRepository repo : GitRepositoryManager.getInstance(project).getRepositories()) {
            for (GitRemote remote : repo.getRemotes()) urls.addAll(remote.getUrls());
        }
        return urls.isEmpty() ? "none (no Git repository in this project)" : String.join(", ", urls);
    }

    static @Nullable Location locate(@NotNull Project project, @NotNull PrLink link) {
        for (GitRepository repo : GitRepositoryManager.getInstance(project).getRepositories()) {
            for (GitRemote remote : repo.getRemotes()) {
                for (String url : remote.getUrls()) {
                    if (PrLink.remoteMatches(url, link.fullName())) return new Location(repo, remote, url);
                }
            }
        }
        return null;
    }
}
