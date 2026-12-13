package utils;

import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vcs.FilePath;
import com.intellij.openapi.vcs.VcsException;
import com.intellij.openapi.vcs.changes.Change;
import com.intellij.openapi.vcs.changes.ContentRevision;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.vcsUtil.VcsUtil;
import git4idea.GitContentRevision;
import git4idea.GitRevisionNumber;
import git4idea.changes.GitChangeUtils;
import git4idea.commands.Git;
import git4idea.commands.GitCommand;
import git4idea.commands.GitLineHandler;
import git4idea.history.GitHistoryUtils;
import git4idea.repo.GitRepository;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import system.Defs;

import java.util.*;

import static com.intellij.openapi.vcs.history.VcsDiffUtil.createChangesWithCurrentContentForFile;

/**
 * Utility class for Git operations
 */
public class GitUtil {
    private static final Logger LOG = Defs.getLogger(GitUtil.class);

    /**
     * Resolves a Git reference (full or partial hash, tag, or other commit-ish ref,
     * excluding local branches) to a GitReference object. Returns null if resolution
     * fails or if the refSpec is a local branch name.
     *
     * @param repository the target GitRepository
     * @param refSpec    the Git ref (commit hash, tag name, "HEAD~1", etc.)
     * @return a GitRevisionNumber
     */
    @Nullable
    public static GitRevisionNumber resolveGitReference(@NotNull GitRepository repository,
                                                   @NotNull String refSpec) {

        Project project = repository.getProject();
        Git git = Git.getInstance();

        // 2) Try `git rev-parse --verify <refSpec>^{commit}` for all commit-ish refs
        GitLineHandler handler = new GitLineHandler(project, repository.getRoot(), GitCommand.REV_PARSE);
        handler.addParameters("--verify", refSpec + "^{commit}");
        try {
            String hash = git.runCommand(handler)
                    .getOutputOrThrow()
                    .trim();
            if (!hash.isEmpty()) {
                return new GitRevisionNumber(hash);
            }
        } catch (VcsException e) {
            // Git command failed - log for debugging but don't crash
            LOG.debug("Failed to resolve git reference '" + refSpec + "': " + e.getMessage());
        } catch (Exception e) {
            // Catch any other errors (e.g., file system issues, locked files)
            LOG.warn("Unexpected error resolving git reference '" + refSpec + "' in repository " + repository.getRoot().getPath(), e);
        }

        // 3) Nothing matched
        return null;
    }

    /**
     * Resolves the common ancestor of the given ref and the repository's current HEAD.
     * This is the base Git hosting providers use for pull-request diffs, so diffing it against
     * HEAD yields {@code git diff <selectedRef>...HEAD}.
     *
     * @param repository  the target GitRepository
     * @param selectedRef the ref the scope compares against (branch, tag, hash, ...)
     * @return the merge base, or null when it cannot be resolved (unknown ref, unrelated histories)
     */
    @Nullable
    public static GitRevisionNumber resolveMergeBase(@NotNull GitRepository repository,
                                                     @NotNull String selectedRef) {

        Project project = repository.getProject();

        GitLineHandler handler = new GitLineHandler(project, repository.getRoot(), GitCommand.MERGE_BASE);
        handler.addParameters(selectedRef, "HEAD");
        try {
            String hash = Git.getInstance().runCommand(handler)
                    .getOutputOrThrow()
                    .trim();
            if (!hash.isEmpty()) {
                return new GitRevisionNumber(hash);
            }
        } catch (VcsException e) {
            // Expected when the ref is unknown in this repository or histories are unrelated
            LOG.debug("Failed to resolve merge base of '" + selectedRef + "' and HEAD: " + e.getMessage());
        } catch (Exception e) {
            LOG.warn("Unexpected error resolving merge base of '" + selectedRef + "' and HEAD in repository "
                             + repository.getRoot().getPath(), e);
        }

        return null;
    }

    public static @NotNull Collection<Change> getDiffChanges(@NotNull GitRepository repository,
                                                             @NotNull VirtualFile file,
                                                             @NotNull GitRevisionNumber revisionNumber) throws VcsException {
        FilePath filePath = VcsUtil.getFilePath(file);

        Project project = repository.getProject();

        try {
            // Get the current HEAD revision from the repository
            String headRevisionStr = repository.getCurrentRevision();
            if (headRevisionStr == null) {
                throw new VcsException("Could not resolve HEAD reference");
            }
            GitRevisionNumber headRevision = new GitRevisionNumber(headRevisionStr);

            /* Compare target revision to HEAD (not working directory) to get only scope changes.
             * This excludes uncommitted local changes which are handled separately. */
            Collection<Change> changes =
                    GitChangeUtils.getDiff(project, repository.getRoot(), revisionNumber.asString(), headRevision.asString(), Collections.singletonList(filePath));

            if (changes.isEmpty() && GitHistoryUtils.getCurrentRevision(project, filePath, revisionNumber.toString()) == null) {
                throw new VcsException("Could not get diff for base file:" + file + " and revision: " + revisionNumber);
            }

            ContentRevision contentRevision = GitContentRevision.createRevision(filePath, revisionNumber, project);
            return changes.isEmpty() && !filePath.isDirectory() ? createChangesWithCurrentContentForFile(filePath, contentRevision) : changes;
        } catch (VcsException e) {
            // Check if this is a file locking or access issue (common on Windows)
            String message = e.getMessage();
            if (message.contains("lock") || message.contains("unable to open") || message.contains("permission denied") || message.contains("access is denied")) {
                LOG.warn("File access error (possibly locked file) in repository " + repository.getRoot().getPath() + ": " + message);
                // Return empty collection to gracefully ignore this file
                return Collections.emptyList();
            }
            // Re-throw other VcsExceptions
            throw e;
        }
    }


    /** An author as reported by {@code git log}: the email is the stable key, the name is for display. */
    public record Author(String email, String name) {}

    /** Files touched per author email, plus the display name seen for each email. */
    public record AuthorActivity(Map<String, String> names, Map<String, Set<String>> filesByEmail) {}

    private static final char HEADER_MARK = '\u0001';
    private static final char NAME_MARK = '\u0002';

    /**
     * Reads who changed what between {@code base} and HEAD (merge commits excluded).
     * Renames are not detected, so a rename lists both its old and new path.
     */
    @NotNull
    public static AuthorActivity readAuthorActivity(@NotNull GitRepository repository,
                                                    @NotNull GitRevisionNumber base) throws VcsException {
        GitLineHandler handler = new GitLineHandler(repository.getProject(), repository.getRoot(), GitCommand.LOG);
        handler.addParameters("--no-merges", "--no-renames", "-z", "--name-only",
                              "--format=%x01%ae%x02%an", base.asString() + "..HEAD");
        return parseAuthorActivity(Git.getInstance().runCommand(handler).getOutputOrThrow());
    }

    /** Parses the {@code git log -z --name-only --format=%x01%ae%x02%an} output read by {@link #readAuthorActivity}. */
    @NotNull
    public static AuthorActivity parseAuthorActivity(@NotNull String output) {
        Map<String, String> names = new LinkedHashMap<>();
        Map<String, Set<String>> files = new HashMap<>();
        Set<String> current = null;
        for (String raw : output.split("\u0000")) {
            // Each commit's header is followed by a newline before its first path.
            String token = raw.replaceFirst("^\\n+", "");
            if (token.isEmpty()) continue;
            int mark = token.indexOf(HEADER_MARK);
            if (mark >= 0) {
                int nameMark = token.indexOf(NAME_MARK);
                String email = token.substring(mark + 1, nameMark).toLowerCase(Locale.ROOT);
                names.putIfAbsent(email, token.substring(nameMark + 1));
                current = files.computeIfAbsent(email, k -> new HashSet<>());
                continue;
            }
            if (current != null) current.add(token);
        }
        return new AuthorActivity(names, files);
    }

    /** Lists the authors of commits between {@code base} and HEAD. */
    @NotNull
    public static List<Author> listAuthors(@NotNull GitRepository repository,
                                           @NotNull GitRevisionNumber base) throws VcsException {
        List<Author> authors = new ArrayList<>();
        readAuthorActivity(repository, base).names().forEach((email, name) -> authors.add(new Author(email, name)));
        authors.sort(Comparator.comparing(a -> a.name().toLowerCase(Locale.ROOT)));
        return authors;
    }

    /**
     * Returns the paths whose diff should stay visible for {@code filter}: with "include", files
     * touched by a selected author; with "exclude", files touched by anyone but the selected authors.
     */
    @NotNull
    public static Set<String> filterPaths(@NotNull AuthorActivity activity, @NotNull Collection<String> selectedEmails,
                                          boolean exclude) {
        Set<String> selected = new HashSet<>();
        selectedEmails.forEach(e -> selected.add(e.toLowerCase(Locale.ROOT)));
        Set<String> result = new HashSet<>();
        activity.filesByEmail().forEach((email, paths) -> {
            if (selected.contains(email) != exclude) result.addAll(paths);
        });
        return result;
    }

}
