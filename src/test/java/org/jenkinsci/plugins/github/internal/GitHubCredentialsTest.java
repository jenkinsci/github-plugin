package org.jenkinsci.plugins.github.internal;

import com.cloudbees.plugins.credentials.CredentialsScope;
import com.cloudbees.plugins.credentials.common.StandardCredentials;
import hudson.util.Secret;
import java.io.IOException;
import java.lang.reflect.Method;
import org.jenkinsci.plugins.github_branch_source.GitHubAppCredentials;
import org.jenkinsci.plugins.github_branch_source.GitHubAppUsageContext;
import org.jenkinsci.plugins.github_branch_source.app_credentials.AccessInferredOwner;
import org.jenkinsci.plugins.github_branch_source.app_credentials.AccessibleRepositories;
import org.junit.jupiter.api.Test;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.sameInstance;
import static org.junit.jupiter.api.Assertions.assertThrows;

class GitHubCredentialsTest {

    @Test
    void contextualizesGitHubAppCredentialsWithRepositoryOwner() throws Exception {
        GitHubAppCredentials credentials = new GitHubAppCredentials(
                CredentialsScope.GLOBAL,
                "github-app",
                "",
                "app-id",
                Secret.fromString("private-key")
        );
        credentials.setRepositoryAccessStrategy(new AccessInferredOwner());

        StandardCredentials contextualized = GitHubCredentials.contextualize(credentials, "Aer-Lingus");

        assertThat(contextualized, not(sameInstance(credentials)));
        Method getAccessibleRepositories =
                GitHubAppCredentials.class.getDeclaredMethod("getAccessibleRepositories");
        getAccessibleRepositories.setAccessible(true);
        AccessibleRepositories repositories =
                (AccessibleRepositories) getAccessibleRepositories.invoke(contextualized);
        assertThat(repositories.getOwner(), is("Aer-Lingus"));
        assertThat(repositories.getRepositories(), empty());
    }

    @Test
    void reportsContextualizationFailures() {
        FailingGitHubAppCredentials credentials = new FailingGitHubAppCredentials();

        IOException exception = assertThrows(
                IOException.class,
                () -> GitHubCredentials.contextualize(credentials, "Aer-Lingus")
        );

        assertThat(exception.getMessage(), is("Failed to contextualize GitHub App credentials"));
    }

    private static class FailingGitHubAppCredentials extends GitHubAppCredentials {

        FailingGitHubAppCredentials() {
            super(CredentialsScope.GLOBAL, "github-app", "", "app-id", Secret.fromString("private-key"));
        }

        @Override
        public GitHubAppCredentials contextualize(GitHubAppUsageContext context) {
            throw new IllegalStateException("contextualization failed");
        }
    }
}
