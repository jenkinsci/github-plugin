package org.jenkinsci.plugins.github.config;

import com.cloudbees.plugins.credentials.CredentialsScope;
import com.cloudbees.plugins.credentials.SystemCredentialsProvider;
import com.cloudbees.plugins.credentials.domains.Domain;
import hudson.security.GlobalMatrixAuthorizationStrategy;
import hudson.util.Secret;
import jenkins.model.Jenkins;
import org.htmlunit.HttpMethod;
import org.htmlunit.Page;
import org.htmlunit.WebRequest;
import org.jenkinsci.plugins.github.GitHubPlugin;
import org.jenkinsci.plugins.github_branch_source.GitHubAppCredentials;
import org.jenkinsci.plugins.plaincredentials.impl.StringCredentialsImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.Issue;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;
import org.kohsuke.github.GitHub;

import java.net.URL;
import java.util.Arrays;
import java.util.Collections;
import java.util.Objects;
import java.util.stream.Collectors;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;

/**
 * @author lanwen (Merkushev Kirill)
 */
@WithJenkins
class GitHubPluginConfigTest {

    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule rule) throws Exception {
        j = rule;
    }

    @Test
    void shouldNotManageHooksOnEmptyCreds() throws Exception {
        assertThat(GitHubPlugin.configuration().isManageHooks(), is(false));
    }

    @Test
    void shouldManageHooksOnManagedConfig() throws Exception {
        GitHubPlugin.configuration().getConfigs().add(new GitHubServerConfig(""));
        assertThat(GitHubPlugin.configuration().isManageHooks(), is(true));
    }

    @Test
    void shouldNotManageHooksOnNotManagedConfig() throws Exception {
        GitHubServerConfig conf = new GitHubServerConfig("");
        conf.setManageHooks(false);
        GitHubPlugin.configuration().getConfigs().add(conf);
        assertThat(GitHubPlugin.configuration().isManageHooks(), is(false));
    }

    @Test
    void shouldCacheGitHubAppClientsByRepositoryOwner() throws Exception {
        GitHubAppCredentials credentials = new GitHubAppCredentials(
                CredentialsScope.GLOBAL,
                "github-app",
                "",
                "app-id",
                Secret.fromString("private-key")
        );
        SystemCredentialsProvider.getInstance().setDomainCredentialsMap(
                Collections.singletonMap(Domain.global(), Collections.singletonList(credentials))
        );
        GitHubServerConfig config = new GitHubServerConfig("github-app");
        GitHub aerLingus = mock(GitHub.class);
        GitHub other = mock(GitHub.class);
        config.setCachedClient("Aer-Lingus", aerLingus);
        config.setCachedClient("Other", other);
        GitHubPlugin.configuration().setConfigs(Collections.singletonList(config));

        GitHub resolved = GitHubPlugin.configuration()
                .findGithubConfig(input -> true, "aer-lingus")
                .iterator()
                .next();

        assertSame(aerLingus, resolved);
    }

    @Test
    void shouldSupportFindingConfigsWithoutRepositoryOwner() {
        GitHubServerConfig config = new GitHubServerConfig("");
        GitHub expected = mock(GitHub.class);
        config.setCachedClient(expected);
        GitHubPlugin.configuration().setConfigs(Collections.singletonList(config));

        GitHub resolved = GitHubPlugin.configuration()
                .findGithubConfig(input -> true)
                .iterator()
                .next();

        assertSame(expected, resolved);
    }

    @Test
    void shouldCreateAndCacheGitHubAppClientForRepositoryOwner() {
        GitHubAppCredentials credentials = new GitHubAppCredentials(
                CredentialsScope.GLOBAL,
                "github-app",
                "",
                "app-id",
                Secret.fromString("private-key")
        );
        SystemCredentialsProvider.getInstance().setDomainCredentialsMap(
                Collections.singletonMap(Domain.global(), Collections.singletonList(credentials))
        );
        GitHubServerConfig config = new GitHubServerConfig("github-app");
        config.setApiUrl("http://localhost:1");
        GitHubPlugin.configuration().setConfigs(Collections.singletonList(config));

        GitHub first = GitHubPlugin.configuration()
                .findGithubConfig(input -> true, "Aer-Lingus")
                .iterator()
                .next();
        GitHub second = GitHubPlugin.configuration()
                .findGithubConfig(input -> true, "aer-lingus")
                .iterator()
                .next();

        assertNotNull(first);
        assertSame(first, second);
    }

    @Test
    @Issue("SECURITY-799")
    void shouldNotAllowSSRFUsingHookUrl() throws Exception {
        final String targetUrl = "www.google.com";
        final URL urlForSSRF = new URL(j.getURL() + "descriptorByName/github-plugin-configuration/checkHookUrl?value=" + targetUrl);

        j.jenkins.setCrumbIssuer(null);
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());

        GlobalMatrixAuthorizationStrategy strategy = new GlobalMatrixAuthorizationStrategy();
        strategy.add(Jenkins.ADMINISTER, "admin");
        strategy.add(Jenkins.READ, "user");
        j.jenkins.setAuthorizationStrategy(strategy);

        { // as read-only user
            JenkinsRule.WebClient wc = j.createWebClient();
            wc.getOptions().setThrowExceptionOnFailingStatusCode(false);
            wc.login("user");

            Page page = wc.getPage(new WebRequest(urlForSSRF, HttpMethod.POST));
            assertThat(page.getWebResponse().getStatusCode(), equalTo(403));
        }
        { // as admin
            JenkinsRule.WebClient wc = j.createWebClient();
            wc.getOptions().setThrowExceptionOnFailingStatusCode(false);
            wc.login("admin");

            Page page = wc.getPage(new WebRequest(urlForSSRF, HttpMethod.POST));
            assertThat(page.getWebResponse().getStatusCode(), equalTo(200));
        }
        {// even admin must use POST
            JenkinsRule.WebClient wc = j.createWebClient();
            wc.getOptions().setThrowExceptionOnFailingStatusCode(false);
            wc.login("admin");

            Page page = wc.getPage(new WebRequest(urlForSSRF, HttpMethod.GET));
            assertThat(page.getWebResponse().getStatusCode(), not(equalTo(200)));
        }
    }

    @Test
    @Issue("JENKINS-62097")
    void configRoundtrip() throws Exception {
        assertHookSecrets("");
        j.configRoundtrip();
        assertHookSecrets("");
        SystemCredentialsProvider.getInstance().setDomainCredentialsMap(Collections.singletonMap(Domain.global(), Arrays.asList(
                new StringCredentialsImpl(CredentialsScope.SYSTEM, "one", null, Secret.fromString("#1")),
                new StringCredentialsImpl(CredentialsScope.SYSTEM, "two", null, Secret.fromString("#2")))));
        GitHubPlugin.configuration().setHookSecretConfigs(Arrays.asList(new HookSecretConfig("one"), new HookSecretConfig("two")));
        assertHookSecrets("#1; #2");
        j.configRoundtrip();
        assertHookSecrets("#1; #2");
    }

    private void assertHookSecrets(String expected) {
        assertEquals(expected, GitHubPlugin.configuration().getHookSecretConfigs().stream().map(HookSecretConfig::getHookSecret).filter(Objects::nonNull).map(Secret::getPlainText).collect(Collectors.joining("; ")));
    }

}
