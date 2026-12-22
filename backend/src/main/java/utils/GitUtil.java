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
import settings.GitScopeSettings;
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


    /**
     * Repository-relative paths of the text files whose changes between {@code base} and HEAD are
     * whitespace only: {@code git diff --numstat} counts changed lines for them, {@code -w} none.
     * Mode-only changes and binary files are never included.
     */
    @NotNull
    public static Set<String> readWhitespaceOnlyPaths(@NotNull GitRepository repository,
                                                      @NotNull GitRevisionNumber base) throws VcsException {
        Set<String> paths = changedLinePaths(numstat(repository, base, false));
        paths.removeAll(changedLinePaths(numstat(repository, base, true)));
        return paths;
    }

    private static String numstat(GitRepository repository, GitRevisionNumber base, boolean ignoreWhitespace)
            throws VcsException {
        GitLineHandler handler = new GitLineHandler(repository.getProject(), repository.getRoot(), GitCommand.DIFF);
        handler.setSilent(true);
        handler.addParameters("--numstat", "--no-renames", "-z");
        if (ignoreWhitespace) handler.addParameters("--ignore-all-space");
        handler.addParameters(base.asString(), "HEAD");
        handler.endOptions();
        return Git.getInstance().runCommand(handler).getOutputOrThrow();
    }

    /**
     * Paths with added or deleted lines in {@code git diff --numstat --no-renames -z} output
     * ({@code added\tdeleted\tpath\0} per file; binary files count as "-").
     */
    @NotNull
    static Set<String> changedLinePaths(@NotNull String numstat) {
        Set<String> paths = new HashSet<>();
        for (String entry : numstat.split("\0")) {
            String[] fields = entry.stripLeading().split("\t", 3);
            if (fields.length < 3) continue;
            boolean binary = fields[0].equals("-") || fields[1].equals("-");
            if (binary || !fields[0].equals("0") || !fields[1].equals("0")) paths.add(fields[2]);
        }
        return paths;
    }

    /** An author as reported by {@code git log}: the email is the stable key, the name is for display. */
    public record Author(String email, String name) {}

    /**
     * Who changed what between a base and HEAD.
     *
     * @param names         display name per author email (lower case), in log order
     * @param authorsByPath author emails per repository-relative path
     */
    public record AuthorActivity(Map<String, String> names, Map<String, Set<String>> authorsByPath) {}

    private static final char HEADER_MARK = '\u0001';
    private static final char NAME_MARK = '\u0002';

    /**
     * Reads who changed what between {@code base} and HEAD, crediting merge commits as
     * {@code mergeMode} says. Renames are not detected, so a rename lists both its old and new path.
     */
    @NotNull
    public static AuthorActivity readAuthorActivity(@NotNull GitRepository repository,
                                                    @NotNull GitRevisionNumber base,
                                                    @NotNull GitScopeSettings.AuthorMergeMode mergeMode)
            throws VcsException {
        boolean resolutionsOnly = mergeMode == GitScopeSettings.AuthorMergeMode.CONFLICT_RESOLUTIONS;
        GitLineHandler handler = new GitLineHandler(repository.getProject(), repository.getRoot(), GitCommand.LOG);
        handler.setSilent(true);
        /* --name-only lists every file a merge changed against all parents, which includes files git
         * merged cleanly; resolutions are read from the merges' --cc patches below instead. */
        handler.addParameters(resolutionsOnly ? "--no-merges" : mergeMode.gitLogOption(), "--no-renames", "-z",
                              "--name-only", "--format=%x01%ae%x02%an", base.asString() + "..HEAD");
        AuthorActivity activity = parseAuthorActivity(Git.getInstance().runCommand(handler).getOutputOrThrow());
        if (!resolutionsOnly) return activity;

        GitLineHandler merges = new GitLineHandler(repository.getProject(), repository.getRoot(), GitCommand.LOG);
        merges.setSilent(true);
        merges.addParameters("--merges", "--cc", "--no-renames", "--format=%x01%ae%x02%an", base.asString() + "..HEAD");
        addMergeResolutions(activity, Git.getInstance().runCommand(merges).getOutputOrThrow());
        return activity;
    }

    /**
     * Credits each merge's author with the files where its {@code git log --merges --cc} patch has a
     * line that differs from every parent ({@link #isMergeOwnLine}). A conflict resolved by keeping
     * each side's lines as they were leaves those lines to their original authors.
     */
    public static void addMergeResolutions(@NotNull AuthorActivity activity, @NotNull String output) {
        String email = null;
        String path = null;
        int width = -1; // Prefix columns of the current hunk (one per parent); -1 outside a hunk.
        for (String line : output.split("\n")) {
            int mark = line.indexOf(HEADER_MARK);
            if (mark >= 0) {
                int nameMark = line.indexOf(NAME_MARK);
                email = line.substring(mark + 1, nameMark).toLowerCase(Locale.ROOT);
                activity.names().putIfAbsent(email, line.substring(nameMark + 1));
                path = null;
                width = -1;
            } else if (line.startsWith("diff ")) {
                path = line.startsWith("diff --cc ") ? unquote(line.substring("diff --cc ".length())) : null;
                width = -1;
            } else if (line.startsWith("@@")) {
                width = hunkWidth(line);
            } else if (email != null && path != null && isMergeOwnLine(line, width)) {
                activity.authorsByPath().computeIfAbsent(path, k -> new HashSet<>()).add(email);
            }
        }
    }

    /** Number of prefix columns (one per parent) of the hunk a {@code @@} header starts. */
    private static int hunkWidth(String header) {
        int ats = 0;
        while (ats < header.length() && header.charAt(ats) == '@') ats++;
        return ats - 1;
    }

    /**
     * Whether a hunk line differs from every parent: added ({@code ++}) or removed ({@code --}) in
     * all prefix columns. A line with a mark in only some columns was taken from one parent as is.
     */
    private static boolean isMergeOwnLine(String line, int width) {
        if (width <= 0 || line.length() < width) return false;
        String prefix = line.substring(0, width);
        return prefix.chars().allMatch(c -> c == '+') || prefix.chars().allMatch(c -> c == '-');
    }

    /** Undoes git's C-style quoting of a path with special characters (only the common escapes). */
    private static String unquote(String path) {
        if (path.length() < 2 || !path.startsWith("\"") || !path.endsWith("\"")) return path;
        return path.substring(1, path.length() - 1).replace("\\\"", "\"").replace("\\\\", "\\");
    }

    /**
     * Parses the {@code git log -z --name-only --format=%x01%ae%x02%an} output read by
     * {@link #readAuthorActivity}. A merge commit that credits nothing is a header without paths.
     */
    @NotNull
    public static AuthorActivity parseAuthorActivity(@NotNull String output) {
        Map<String, String> names = new LinkedHashMap<>();
        Map<String, Set<String>> authorsByPath = new HashMap<>();
        String currentEmail = null;
        for (String raw : output.split("\u0000")) {
            // Each commit's header is followed by a newline before its first path.
            String token = raw.replaceFirst("^\\n+", "");
            if (token.isEmpty()) continue;
            int mark = token.indexOf(HEADER_MARK);
            if (mark >= 0) {
                int nameMark = token.indexOf(NAME_MARK);
                String email = token.substring(mark + 1, nameMark).toLowerCase(Locale.ROOT);
                names.putIfAbsent(email, token.substring(nameMark + 1));
                currentEmail = email;
                continue;
            }
            if (currentEmail != null) {
                authorsByPath.computeIfAbsent(token, k -> new HashSet<>()).add(currentEmail);
            }
        }
        return new AuthorActivity(names, authorsByPath);
    }

    /** Lists the authors in {@code activity}, sorted by display name. */
    @NotNull
    public static List<Author> listAuthors(@NotNull AuthorActivity activity) {
        List<Author> authors = new ArrayList<>();
        activity.names().forEach((email, name) -> authors.add(new Author(email, name)));
        authors.sort(Comparator.comparing(a -> a.name().toLowerCase(Locale.ROOT)));
        return authors;
    }

    /**
     * Decides whether a changed file stays visible under an author filter.
     * Focus mode keeps it when a selected author touched any of {@code paths}. Exclude mode hides it
     * only when every author who touched it is selected; a file no commit in the range touched
     * (e.g. one changed on the base side of a non-range scope) is kept, since no selected author
     * is responsible for it.
     *
     * @param paths repository-relative paths of the change (both sides of a rename or move)
     */
    public static boolean keepsChange(@NotNull AuthorActivity activity, @NotNull Collection<String> selectedEmails,
                                      boolean exclude, @NotNull Collection<String> paths) {
        Set<String> authors = new HashSet<>();
        paths.forEach(path -> authors.addAll(activity.authorsByPath().getOrDefault(path, Set.of())));
        return keepsAuthors(authors, selectedEmails, exclude);
    }

    /**
     * The author filter rule for one changed file or hunk, given the authors responsible for it.
     * Focus mode keeps it when a selected author is among them; exclude mode hides it only when
     * every one of them is selected, so a change nobody in the range is responsible for stays.
     */
    public static boolean keepsAuthors(@NotNull Collection<String> authors, @NotNull Collection<String> selectedEmails,
                                       boolean exclude) {
        Set<String> selected = new HashSet<>();
        selectedEmails.forEach(e -> selected.add(e.toLowerCase(Locale.ROOT)));
        if (!exclude) {
            return authors.stream().anyMatch(selected::contains);
        }
        return authors.isEmpty() || !selected.containsAll(authors);
    }

    /**
     * Who wrote and who removed the lines of one file over {@code base..HEAD}.
     *
     * @param lineAuthors author email per line at HEAD (see {@link #readLineAuthors})
     * @param removedBy   author emails per removed line content (see {@link #parseRemovedLines})
     */
    public record FileAuthorship(List<String> lineAuthors, Map<String, Set<String>> removedBy) {}

    /** Reads {@link FileAuthorship} for {@code relativePath}, crediting merges as {@code mergeMode} says. */
    @NotNull
    public static FileAuthorship readFileAuthorship(@NotNull GitRepository repository, @NotNull GitRevisionNumber base,
                                                    @NotNull String relativePath,
                                                    @NotNull GitScopeSettings.AuthorMergeMode mergeMode)
            throws VcsException {
        List<String> lineAuthors = readLineAuthors(repository, base, relativePath, mergeMode);
        GitLineHandler handler = new GitLineHandler(repository.getProject(), repository.getRoot(), GitCommand.LOG);
        handler.setSilent(true);
        handler.addParameters(mergeMode.gitLogOption(), "-p", "--no-renames", "--no-color", "--format=%x01%ae%x02%an",
                              base.asString() + "..HEAD");
        handler.endOptions();
        handler.addParameters(relativePath);
        return new FileAuthorship(lineAuthors, parseRemovedLines(Git.getInstance().runCommand(handler).getOutputOrThrow()));
    }

    /**
     * Parses {@code git log -p --format=%x01%ae%x02%an} output (plain or combined diffs) into the
     * authors who removed each line content. A merge only removes the lines gone from every parent
     * ({@code --}); one removed from a single column was dropped by the other side's commits. Lines
     * without a letter or digit (braces, blank lines) are too common to tell who removed them and
     * are left out.
     */
    @NotNull
    public static Map<String, Set<String>> parseRemovedLines(@NotNull String output) {
        Map<String, Set<String>> removedBy = new HashMap<>();
        String email = null;
        int width = -1; // Prefix columns of the current hunk (one per parent); -1 outside a hunk.
        for (String line : output.split("\n")) {
            int mark = line.indexOf(HEADER_MARK);
            if (mark >= 0) {
                email = line.substring(mark + 1, line.indexOf(NAME_MARK)).toLowerCase(Locale.ROOT);
                width = -1;
            } else if (line.startsWith("diff ")) {
                width = -1;
            } else if (line.startsWith("@@")) {
                width = hunkWidth(line);
            } else if (email != null && isMergeOwnLine(line, width) && line.charAt(0) == '-') {
                String content = stripCr(line.substring(width));
                if (isDistinctive(content)) removedBy.computeIfAbsent(content, k -> new HashSet<>()).add(email);
            }
        }
        return removedBy;
    }

    /** Whether a line says enough (has a letter or digit) to be matched to whoever removed it. */
    public static boolean isDistinctive(@NotNull String line) {
        return line.chars().anyMatch(Character::isLetterOrDigit);
    }

    public static @NotNull String stripCr(@NotNull String line) {
        return line.endsWith("\r") ? line.substring(0, line.length() - 1) : line;
    }

    /**
     * Reads the author of each line of {@code relativePath} at HEAD, blaming only the commits in
     * {@code base..HEAD}: index {@code i} is line {@code i + 1}'s author email (lower case), or null
     * for a line older than the range or written by a merge commit the merge mode does not credit.
     */
    @NotNull
    public static List<String> readLineAuthors(@NotNull GitRepository repository, @NotNull GitRevisionNumber base,
                                               @NotNull String relativePath,
                                               @NotNull GitScopeSettings.AuthorMergeMode mergeMode)
            throws VcsException {
        GitLineHandler handler = new GitLineHandler(repository.getProject(), repository.getRoot(), GitCommand.BLAME);
        handler.setSilent(true);
        handler.addParameters("--porcelain");
        if (mergeMode == GitScopeSettings.AuthorMergeMode.FIRST_PARENT) {
            // What a merge brought in is blamed on the merge itself, as the first-parent log credits it.
            handler.addParameters("--first-parent");
        }
        handler.addParameters(base.asString() + "..HEAD");
        handler.endOptions();
        handler.addParameters(relativePath);
        String output = Git.getInstance().runCommand(handler).getOutputOrThrow();

        Set<String> uncredited = Set.of();
        if (mergeMode == GitScopeSettings.AuthorMergeMode.IGNORE) {
            GitLineHandler merges = new GitLineHandler(repository.getProject(), repository.getRoot(), GitCommand.REV_LIST);
            merges.setSilent(true);
            merges.addParameters("--merges", base.asString() + "..HEAD");
            uncredited = new HashSet<>(Git.getInstance().runCommand(merges).getOutputOrThrow().lines().toList());
        }
        return parseLineAuthors(output, uncredited);
    }

    /**
     * Parses {@code git blame --porcelain} output into per-line author emails (see
     * {@link #readLineAuthors}). Boundary commits and {@code uncreditedCommits} give null.
     */
    @NotNull
    public static List<String> parseLineAuthors(@NotNull String output, @NotNull Set<String> uncreditedCommits) {
        Map<String, String> emailByCommit = new HashMap<>();
        Set<String> boundaries = new HashSet<>();
        List<String> authors = new ArrayList<>();
        String commit = null;
        int finalLine = 0;
        for (String line : output.split("\n", -1)) {
            if (line.startsWith("\t")) {
                // The line's content ends its entry.
                String email = boundaries.contains(commit) || uncreditedCommits.contains(commit)
                        ? null : emailByCommit.get(commit);
                while (authors.size() < finalLine) authors.add(null);
                authors.set(finalLine - 1, email);
                continue;
            }
            if (line.startsWith("author-mail ")) {
                String mail = line.substring("author-mail ".length()).trim();
                if (mail.startsWith("<") && mail.endsWith(">")) mail = mail.substring(1, mail.length() - 1);
                emailByCommit.put(commit, mail.toLowerCase(Locale.ROOT));
            } else if (line.equals("boundary")) {
                boundaries.add(commit);
            } else {
                String[] header = line.split(" ");
                if (header.length >= 3 && header[0].length() >= 40 && header[0].matches("[0-9a-f]+")) {
                    commit = header[0];
                    finalLine = Integer.parseInt(header[2]);
                }
            }
        }
        return authors;
    }

}
