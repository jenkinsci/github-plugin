package org.jenkinsci.plugins.github.internal;

import com.cloudbees.plugins.credentials.Credentials;
import com.cloudbees.plugins.credentials.CredentialsMatcher;
import com.cloudbees.plugins.credentials.common.StandardCredentials;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

import static com.cloudbees.plugins.credentials.CredentialsProvider.findCredentialByIdInItemGroup;

/**
 * Identifies credentials supported by the GitHub server configuration.
 *
 * @since FIXME
 */
@Restricted(NoExternalUse.class)
public final class GitHubCredentials {

    private static final String GITHUB_APP_CREDENTIALS_CLASS =
            "org.jenkinsci.plugins.github_branch_source.GitHubAppCredentials";

    private GitHubCredentials() {
    }

    /**
     * Finds standard credentials by identifier.
     *
     * @param credentialsId configured Jenkins credentials identifier
     * @return credentials, or {@code null} when none are found
     */
    public static StandardCredentials find(String credentialsId) {
        return findCredentialByIdInItemGroup(
                credentialsId,
                StandardCredentials.class,
                null,
                null,
                null
        );
    }

    /**
     * Returns a matcher that accepts GitHub App credentials.
     *
     * @return GitHub App credentials matcher
     */
    public static CredentialsMatcher gitHubAppCredentialsMatcher() {
        return GitHubCredentials::isGitHubAppCredentials;
    }

    /**
     * Checks whether credentials are provided by the GitHub Branch Source plugin's GitHub App implementation.
     *
     * @param credentials credentials to inspect
     * @return {@code true} for GitHub App credentials
     */
    public static boolean isGitHubAppCredentials(Credentials credentials) {
        for (Class<?> type = credentials != null ? credentials.getClass() : null;
             type != null;
             type = type.getSuperclass()) {
            if (GITHUB_APP_CREDENTIALS_CLASS.equals(type.getName())) {
                return true;
            }
        }
        return false;
    }
}
