package org.jenkinsci.plugins.github.internal;

import com.cloudbees.plugins.credentials.CredentialsScope;
import com.cloudbees.plugins.credentials.common.StandardCredentials;
import hudson.util.Secret;
import java.lang.reflect.Method;
import org.jenkinsci.plugins.github_branch_source.GitHubAppCredentials;
import org.jenkinsci.plugins.github_branch_source.app_credentials.AccessInferredOwner;
import org.jenkinsci.plugins.github_branch_source.app_credentials.AccessibleRepositories;
import org.junit.jupiter.api.Test;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.sameInstance;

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
}
