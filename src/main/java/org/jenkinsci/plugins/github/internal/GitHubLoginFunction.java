package org.jenkinsci.plugins.github.internal;

import com.cloudbees.jenkins.GitHubWebHook;
import com.cloudbees.plugins.credentials.common.StandardCredentials;
import com.cloudbees.plugins.credentials.common.StandardUsernamePasswordCredentials;
import hudson.util.Secret;
import io.jenkins.plugins.okhttp.api.JenkinsOkHttpClient;
import okhttp3.Cache;
import okhttp3.OkHttpClient;
import jenkins.model.Jenkins;
import org.jenkinsci.plugins.github.config.GitHubServerConfig;
import org.jenkinsci.plugins.github.util.misc.NullSafeFunction;
import org.jenkinsci.plugins.plaincredentials.StringCredentials;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;
import org.kohsuke.github.GitHub;
import org.kohsuke.github.GitHubBuilder;
import org.kohsuke.github.RateLimitHandler;
import org.kohsuke.github.authorization.AuthorizationProvider;
import org.kohsuke.github.authorization.ImmutableAuthorizationProvider;
import org.kohsuke.github.extras.okhttp3.OkHttpGitHubConnector;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import edu.umd.cs.findbugs.annotations.NonNull;
import java.io.IOException;
import java.net.MalformedURLException;
import java.net.Proxy;
import java.net.URL;

import static org.apache.commons.lang3.StringUtils.defaultIfBlank;
import static org.apache.commons.lang3.StringUtils.isBlank;
import static org.apache.commons.lang3.StringUtils.isNotBlank;
import static org.jenkinsci.plugins.github.config.GitHubServerConfig.GITHUB_URL;
import static org.jenkinsci.plugins.github.config.GitHubServerConfig.tokenFor;
import static org.jenkinsci.plugins.github.internal.GitHubCredentials.contextualize;
import static org.jenkinsci.plugins.github.internal.GitHubCredentials.find;
import static org.jenkinsci.plugins.github.internal.GitHubCredentials.isGitHubAppCredentials;
import static org.jenkinsci.plugins.github.internal.GitHubClientCacheOps.toCacheDir;

/**
 * Converts server config to authorized GH instance on {@link #applyNullSafe(GitHubServerConfig)}.
 * If login process is not successful it returns null
 *
 * Uses okHttp (https://github.com/square/okhttp) as connector to have ability to use cache and proxy
 * The capacity of cache can be changed in advanced section of global configuration for plugin
 *
 * Don't use this class in any place directly
 * as of it have public static factory {@link GitHubServerConfig#loginToGithub()}
 *
 * @author lanwen (Merkushev Kirill)
 * @see GitHubServerConfig#loginToGithub()
 */
@Restricted(NoExternalUse.class)
public class GitHubLoginFunction extends NullSafeFunction<GitHubServerConfig, GitHub> {

    private static final OkHttpClient BASECLIENT = JenkinsOkHttpClient.newClientBuilder(new OkHttpClient()).build();
    private static final Logger LOGGER = LoggerFactory.getLogger(GitHubLoginFunction.class);

    private final OkHttpClient baseClient;
    private final String owner;

    public GitHubLoginFunction() {
        this(BASECLIENT, null);
    }

    /**
     * Creates a login function for repository operations owned by the supplied account.
     *
     * @param owner repository owner used to select a GitHub App installation
     * @since FIXME
     */
    public GitHubLoginFunction(String owner) {
        this(BASECLIENT, owner);
    }

    /**
     * @param baseClient client to derive each connection's client from; tests pass their own
     */
    GitHubLoginFunction(OkHttpClient baseClient) {
        this(baseClient, null);
    }

    /**
     * @param baseClient client to derive each connection's client from; tests pass their own
     * @param owner repository owner used to select a GitHub App installation
     */
    GitHubLoginFunction(OkHttpClient baseClient, String owner) {
        this.baseClient = baseClient;
        this.owner = owner;
    }

    /**
     * Called by {@link #apply(Object)}
     * Logins to GH and returns client instance
     *
     * @param github config with the credentials identifier
     *
     * @return authorized client or null on login error
     */
    @Override
    @CheckForNull
    protected GitHub applyNullSafe(@NonNull GitHubServerConfig github) {
        try {
            GitHubBuilder builder = new GitHubBuilder()
                    .withAuthorizationProvider(authorizationProvider(github.getCredentialsId()))
                    .withConnector(connector(github))
                    .withRateLimitHandler(RateLimitHandler.FAIL);
            if (isNotBlank(github.getApiUrl())) {
                builder.withEndpoint(github.getApiUrl());
            }
            LOGGER.debug("Create new GH client with creds id {}", github.getCredentialsId());
            return builder.build();
        } catch (IOException e) {
            LOGGER.warn("Failed to login with creds {}", github.getCredentialsId(), e);
            return null;
        }
    }

    /**
     * Resolves credentials for each request so renewable credentials can refresh their token.
     *
     * @param credentialsId configured Jenkins credentials identifier
     * @return dynamic GitHub authorization provider
     * @throws IOException if configured credentials are unsupported
     */
    private AuthorizationProvider authorizationProvider(String credentialsId) throws IOException {
        StandardCredentials credentials = contextualize(find(credentialsId), owner);
        if (credentials instanceof StringCredentials) {
            return authorizationProvider(
                    credentialsId,
                    ((StringCredentials) credentials).getSecret().getPlainText()
            );
        }
        if (isGitHubAppCredentials(credentials)) {
            StandardUsernamePasswordCredentials gitHubAppCredentials =
                    (StandardUsernamePasswordCredentials) credentials;
            // GitHubAppCredentials caches installation tokens internally and refreshes them when stale.
            return () -> encodedAuthorization(
                    credentialsId,
                    Secret.toString(gitHubAppCredentials.getPassword())
            );
        }
        if (credentials != null) {
            throw new IOException("Unsupported GitHub credentials type for id " + credentialsId);
        }
        return authorizationProvider(credentialsId, tokenFor(credentialsId));
    }

    private AuthorizationProvider authorizationProvider(String credentialsId, String token) throws IOException {
        String authorization = encodedAuthorization(credentialsId, token);
        return () -> authorization;
    }

    private String encodedAuthorization(String credentialsId, String token) throws IOException {
        if (isBlank(token)) {
            throw new IOException("GitHub credentials are empty for id " + credentialsId);
        }
        return ImmutableAuthorizationProvider.fromOauthToken(token).getEncodedAuthorization();
    }

    /**
     * Uses proxy if configured on pluginManager/advanced page
     *
     * @param apiUrl GitHub's url to build proxy to
     *
     * @return proxy to use it in connector. Should not be null as it can lead to unexpected behaviour
     */
    @NonNull
    private Proxy getProxy(String apiUrl) {
        Jenkins jenkins = GitHubWebHook.getJenkinsInstance();

        if (jenkins.proxy == null) {
            return Proxy.NO_PROXY;
        } else {
            try {
                return jenkins.proxy.createProxy(new URL(apiUrl).getHost());
            } catch (MalformedURLException e) {
                return jenkins.proxy.createProxy(apiUrl);
            }
        }
    }

    /**
     * okHttp connector to be used as backend for GitHub client.
     * Uses proxy of jenkins
     * If cache size > 0, uses cache
     *
     * @return connector to be used as backend for client
     */
    private OkHttpGitHubConnector connector(GitHubServerConfig config) {
        OkHttpClient.Builder builder = baseClient.newBuilder()
            .proxy(getProxy(defaultIfBlank(config.getApiUrl(), GITHUB_URL)));


        // Owner-context clients need separate authorization and must not open the same disk cache concurrently.
        if (config.getClientCacheSize() > 0 && owner == null) {
            Cache cache = toCacheDir().apply(config);
            builder.cache(cache);
        }

        return new OkHttpGitHubConnector(builder.build());
    }
}
