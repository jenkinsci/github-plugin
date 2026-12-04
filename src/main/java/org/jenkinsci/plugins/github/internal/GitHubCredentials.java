package org.jenkinsci.plugins.github.internal;

import com.cloudbees.plugins.credentials.Credentials;
import com.cloudbees.plugins.credentials.CredentialsMatcher;
import com.cloudbees.plugins.credentials.common.StandardCredentials;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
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
    private static final String GITHUB_APP_USAGE_CONTEXT_CLASS =
            "org.jenkinsci.plugins.github_branch_source.GitHubAppUsageContext";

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

    /**
     * Adds a trusted repository-owner context to GitHub App credentials.
     *
     * @param credentials credentials to contextualize
     * @param owner repository owner, or {@code null} when no owner is known
     * @return contextualized credentials, or the original credentials when not using a GitHub App
     * @throws IOException if the optional GitHub Branch Source integration cannot be invoked
     */
    public static StandardCredentials contextualize(StandardCredentials credentials, String owner) throws IOException {
        if (!isGitHubAppCredentials(credentials) || owner == null) {
            return credentials;
        }
        try {
            ClassLoader classLoader = credentials.getClass().getClassLoader();
            Class<?> usageContextClass = Class.forName(GITHUB_APP_USAGE_CONTEXT_CLASS, true, classLoader);
            Object builder = usageContextClass.getMethod("builder").invoke(null);
            Method inferredOwner = builder.getClass().getMethod("inferredOwner", String.class);
            inferredOwner.invoke(builder, owner);
            builder.getClass().getMethod("trust").invoke(builder);
            Object usageContext = builder.getClass().getMethod("build").invoke(builder);
            Object contextualized = credentials.getClass()
                    .getMethod("contextualize", usageContextClass)
                    .invoke(credentials, usageContext);
            return (StandardCredentials) contextualized;
        } catch (ClassNotFoundException | IllegalAccessException | NoSuchMethodException e) {
            throw new IOException("GitHub App credentials do not support repository-owner context", e);
        } catch (InvocationTargetException e) {
            throw new IOException("Failed to contextualize GitHub App credentials", e.getCause());
        }
    }
}
