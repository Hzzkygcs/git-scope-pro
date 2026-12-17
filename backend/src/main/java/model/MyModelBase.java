package model;

import git4idea.repo.GitRepository;

import java.util.List;

public class MyModelBase {
    public TargetBranchMap targetBranchMap = null;

    public String customTabName;

    /** Author emails of this tab's author filter; null or empty means no filter. */
    public List<String> authorFilterEmails;

    /** Whether {@link #authorFilterEmails} are hidden rather than focused. */
    public boolean authorFilterExclude;

    /** Web link of the pull request this tab reviews; null for other tabs. */
    public String pullRequestUrl;

    public String getPullRequestUrl() {
        return pullRequestUrl;
    }

    public void setPullRequestUrl(String pullRequestUrl) {
        this.pullRequestUrl = pullRequestUrl;
    }

    public TargetBranchMap getTargetBranchMap() {
        return targetBranchMap;
    }

    public void setTargetBranchMap(TargetBranchMap targetBranch) {
        this.targetBranchMap = targetBranch;
    }

    public void addTargetBranch(GitRepository repo, String branch) {
        if (targetBranchMap == null) {
            targetBranchMap = TargetBranchMap.create();
        }
        targetBranchMap.add(repo, branch);
    }

    public String getCustomTabName() {
        return customTabName;
    }

    public void setCustomTabName(String customTabName) {
        this.customTabName = customTabName;
    }

    public AuthorFilter getAuthorFilter() {
        AuthorFilter filter = new AuthorFilter(authorFilterEmails, authorFilterExclude);
        return AuthorFilter.isActive(filter) ? filter : null;
    }

    public void setAuthorFilter(AuthorFilter filter) {
        authorFilterEmails = AuthorFilter.isActive(filter) ? filter.emails() : null;
        authorFilterExclude = AuthorFilter.isActive(filter) && filter.exclude();
    }
}
