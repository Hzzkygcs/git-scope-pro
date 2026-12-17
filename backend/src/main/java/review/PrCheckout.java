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
 * Opens a pull request: fetches its two branches, brings the local ones up to date, checks out the
 * source branch and opens a Git Scope tab comparing it with the target branch.
 *
 * <p>Never stashes, resets or force-updates: local branches are only fast-forwarded.
 */
public final class PrCheckout extends Task.Backgroundable {

    private static final Logger LOG = Defs.getLogger(PrCheckout.class);
    private static final String TITLE = "Open Pull Request";

    /** A repository of the project with its remote that a pull request belongs to. */
    record Location(GitRepository repo, GitRemote remote, String remoteUrl) {
        String targetRef(PullRequest pr) {
            return remote.getName() + "/" + pr.targetBranch();
        }
    }

    private final Project project;
    private final PrLink link;
    private final List<String> warnings = new ArrayList<>();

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
        if (!pr.isOpen()) warnings.add("This pull request is " + pr.state().toLowerCase() + ", so its diff may be empty.");
        if (pr.sourceRepo() == null) throw new IOException("The repository of the source branch no longer exists");

        LOG.info("Pull request " + pr.state() + ": " + pr.sourceRepo() + ":" + pr.sourceBranch() + " ("
                + pr.headHash() + ") -> " + pr.targetBranch() + ", fork: " + pr.isFromFork());
        indicator.setText("Fetching branches");
        String targetRef = "refs/remotes/" + location.targetRef(pr);
        fetch(repo, location.remoteUrl(), location.remote().getName(), pr.targetBranch(), targetRef);

        String localSource;
        String sourceRef;
        if (pr.isFromFork()) {
            String forkUrl = PrLink.siblingRemote(location.remoteUrl(), pr.sourceRepo());
            if (forkUrl == null) throw new IOException("Cannot derive the address of the fork " + pr.sourceRepo());
            // Prefixed, so a fork's "main" does not move the local main.
            localSource = "pr/" + link.id() + "/" + pr.sourceBranch();
            sourceRef = "refs/git-scope/pr/" + link.id();
            fetch(repo, forkUrl, forkUrl, pr.sourceBranch(), sourceRef);
        } else {
            localSource = pr.sourceBranch();
            sourceRef = "refs/remotes/" + location.remote().getName() + "/" + pr.sourceBranch();
            fetch(repo, location.remoteUrl(), location.remote().getName(), pr.sourceBranch(), sourceRef);
        }

        updateTarget(repo, pr.targetBranch(), targetRef);
        indicator.setText("Checking out " + localSource);
        checkoutSource(repo, localSource, sourceRef, !pr.isFromFork());

        ApplicationManager.getApplication().invokeLater(() -> {
            project.getService(ViewService.class)
                    .openPullRequestTab(repo, link.url(), "PR #" + link.id(), location.targetRef(pr) + "..HEAD");
            project.getService(PrReviewService.class).refresh(link.url());
        }, project.getDisposed());
        if (!warnings.isEmpty()) {
            Notification.warn(project, TITLE, StringUtil.escapeXmlEntities(String.join("\n", warnings)).replace("\n", "<br>"));
        }
    }

    private void fetch(GitRepository repo, String url, String from, String branch, String toRef) throws VcsException {
        GitLineHandler handler = handler(repo, GitCommand.FETCH, "--no-tags", from, "+refs/heads/" + branch + ":" + toRef);
        // Lets the IDE answer the login prompt of this address.
        handler.setUrl(url);
        LOG.info("git " + handler.printableCommandLine());
        Git.getInstance().runCommand(handler).getOutputOrThrow();
    }

    /** Creates the local target branch or fast-forwards it; a diverged one is left alone. */
    private void updateTarget(GitRepository repo, String branch, String remoteRef) throws VcsException {
        if (!exists(repo, "refs/heads/" + branch)) {
            git(repo, GitCommand.BRANCH, "--track", branch, remoteRef);
            return;
        }
        // Without "+" git only fast-forwards, and it refuses to move a branch that is checked out.
        var result = Git.getInstance().runCommand(handler(repo, GitCommand.FETCH, "--no-tags", ".", remoteRef + ":refs/heads/" + branch));
        if (!result.success()) {
            warnings.add("Local branch " + branch + " was not updated (checked out or diverged). "
                    + "The diff uses the fetched remote branch instead.");
        }
    }

    private void checkoutSource(GitRepository repo, String branch, String ref, boolean track) throws VcsException {
        boolean exists = exists(repo, "refs/heads/" + branch);
        boolean current = branch.equals(git(repo, GitCommand.REV_PARSE, "--abbrev-ref", "HEAD").trim());
        String head = git(repo, GitCommand.REV_PARSE, "HEAD").trim();
        if (current && head.equals(git(repo, GitCommand.REV_PARSE, ref).trim())) return;

        confirmLocalChanges(repo, branch);
        try (AccessToken ignored = DvcsUtil.workingTreeChangeStarted(project, "Check Out Pull Request")) {
            if (!exists) {
                git(repo, GitCommand.CHECKOUT, "-b", branch, track ? "--track" : "--no-track", ref);
                return;
            }
            if (!current) git(repo, GitCommand.CHECKOUT, branch, "--");
            var result = Git.getInstance().runCommand(handler(repo, GitCommand.MERGE, "--ff-only", ref));
            if (!result.success()) {
                warnings.add("Local branch " + branch + " could not be fast-forwarded to the pull request: "
                        + result.getErrorOutputAsJoinedString());
            }
        } finally {
            repo.update();
            VfsUtil.markDirtyAndRefresh(true, true, false, repo.getRoot());
        }
    }

    /** Asks before switching branches with uncommitted changes; cancels the task when declined. */
    private void confirmLocalChanges(GitRepository repo, String branch) throws VcsException {
        if (git(repo, GitCommand.STATUS, "--porcelain", "--untracked-files=no").isBlank()) return;
        boolean[] proceed = {false};
        ApplicationManager.getApplication().invokeAndWait(() -> proceed[0] = Messages.showYesNoDialog(project,
                "You have uncommitted changes. Commit or stash them first to review the pull request on its own.\n\n"
                        + "If you continue, Git carries the changes over to " + branch
                        + " and stops when they would be overwritten. Nothing is stashed.",
                "Uncommitted Changes", "Check Out Anyway", "Cancel", Messages.getWarningIcon()) == Messages.YES);
        if (!proceed[0]) throw new ProcessCanceledException();
    }

    private boolean exists(GitRepository repo, String ref) {
        return Git.getInstance().runCommand(handler(repo, GitCommand.REV_PARSE, "--verify", "--quiet", ref)).success();
    }

    private String git(GitRepository repo, GitCommand command, String... parameters) throws VcsException {
        return Git.getInstance().runCommand(handler(repo, command, parameters)).getOutputOrThrow();
    }

    private GitLineHandler handler(GitRepository repo, GitCommand command, String... parameters) {
        GitLineHandler handler = new GitLineHandler(project, repo.getRoot(), command);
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
