package org.jenkinsci.plugins.github.config;

import com.cloudbees.plugins.credentials.Credentials;
import com.cloudbees.plugins.credentials.CredentialsProvider;
import com.cloudbees.plugins.credentials.CredentialsScope;
import com.cloudbees.plugins.credentials.CredentialsStore;
import com.cloudbees.plugins.credentials.domains.Domain;
import com.cloudbees.plugins.credentials.impl.UsernamePasswordCredentialsImpl;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import net.sf.json.JSONObject;
import hudson.security.ACL;
import hudson.security.ACLContext;
import hudson.security.GlobalMatrixAuthorizationStrategy;
import hudson.util.FormValidation;
import hudson.util.ListBoxModel;
import hudson.util.Secret;
import jenkins.model.Jenkins;
import org.jenkinsci.plugins.github_branch_source.GitHubAppCredentials;
import org.jenkinsci.plugins.plaincredentials.impl.StringCredentialsImpl;
import org.htmlunit.HttpMethod;
import org.htmlunit.Page;
import org.htmlunit.WebRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.For;
import org.jvnet.hudson.test.Issue;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.greaterThan;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.isEmptyOrNullString;
import static org.hamcrest.Matchers.not;
import static org.jenkinsci.plugins.github.config.GitHubServerConfig.GITHUB_URL;

/**
 * Integration counterpart of GitHubServerConfigTest
 */
@WithJenkins
@For(GitHubServerConfig.class)
class GitHubServerConfigIntegrationTest {

    private JenkinsRule j;
   
    private HttpServer server;
    private AttackerServlet attackerServlet;
    private String attackerUrl;

    @BeforeEach
    void setupServer(JenkinsRule rule) throws Exception {
        j = rule;
        setupAttackerServer();
    }

    @Test
    void shouldOfferPatAndGitHubAppCompatibleCredentials() throws Exception {
        setupCredentials("pat", "pat-token");
        CredentialsStore store = CredentialsProvider.lookupStores(j.jenkins).iterator().next();
        store.addCredentials(Domain.global(), new UsernamePasswordCredentialsImpl(
                CredentialsScope.GLOBAL,
                "github-user-pass",
                "",
                "username",
                "password"
        ));
        store.addCredentials(Domain.global(), new GitHubAppCredentials(
                CredentialsScope.GLOBAL,
                "github-app",
                "",
                "app-id",
                Secret.fromString("private-key")
        ));

        GitHubServerConfig.DescriptorImpl descriptor =
                j.jenkins.getDescriptorByType(GitHubServerConfig.DescriptorImpl.class);
        ListBoxModel credentials = descriptor.doFillCredentialsIdItems(GITHUB_URL, "");

        assertThat(credentials.stream().map(option -> option.value).toList(), hasItems("pat", "github-app"));
        assertThat(credentials.stream().map(option -> option.value).toList(), not(hasItem("github-user-pass")));
    }

    @AfterEach
    void stopServer() {
        server.stop(1);
    }

    private void setupAttackerServer() throws Exception {
        this.server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        this.attackerServlet = new AttackerServlet();
        this.server.createContext("/rate_limit", this.attackerServlet);
        this.server.createContext("/user", this.attackerServlet);
        this.server.start();
        InetSocketAddress addr = this.server.getAddress();
        this.attackerUrl = String.format("http://%s:%d", addr.getHostString(), addr.getPort());
    }

    @Test
    @Issue("SECURITY-804")
    void shouldNotAllow_CredentialsLeakage_usingVerifyCredentials() throws Exception {
        final String credentialId = "cred_id";
        final String secret = "my-secret-access-token";

        setupCredentials(credentialId, secret);

        final URL url = new URL(
                j.getURL() +
                        "descriptorByName/org.jenkinsci.plugins.github.config.GitHubServerConfig/verifyCredentials?" +
                        "apiUrl=" + attackerUrl + "&credentialsId=" + credentialId
        );

        j.jenkins.setCrumbIssuer(null);
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());

        GlobalMatrixAuthorizationStrategy strategy = new GlobalMatrixAuthorizationStrategy();
        Jenkins.MANAGE.setEnabled(true);
        strategy.add(Jenkins.MANAGE, "admin");
        strategy.add(Jenkins.READ, "admin");
        strategy.add(Jenkins.READ, "user");
        j.jenkins.setAuthorizationStrategy(strategy);

        { // as read-only user
            JenkinsRule.WebClient wc = j.createWebClient();
            wc.getOptions().setThrowExceptionOnFailingStatusCode(false);
            wc.login("user");

            Page page = wc.getPage(new WebRequest(url, HttpMethod.POST));
            assertThat(page.getWebResponse().getStatusCode(), equalTo(403));

            assertThat(attackerServlet.secretCreds, isEmptyOrNullString());
        }
        { // only admin (with Manage permission) can verify the credentials
            JenkinsRule.WebClient wc = j.createWebClient();
            wc.getOptions().setThrowExceptionOnFailingStatusCode(false);
            wc.login("admin");

            Page page = wc.getPage(new WebRequest(url, HttpMethod.POST));
            assertThat(page.getWebResponse().getStatusCode(), equalTo(200));

            assertThat(attackerServlet.secretCreds, not(isEmptyOrNullString()));
            attackerServlet.secretCreds = null;
        }
        {// even admin must use POST
            JenkinsRule.WebClient wc = j.createWebClient();
            wc.getOptions().setThrowExceptionOnFailingStatusCode(false);
            wc.login("admin");

            Page page = wc.getPage(new WebRequest(url, HttpMethod.GET));
            assertThat(page.getWebResponse().getStatusCode(), not(equalTo(200)));

            assertThat(attackerServlet.secretCreds, isEmptyOrNullString());
        }
    }

    @Test
    void shouldVerifyPatForAuthenticatedUser() throws Exception {
        setupCredentials("pat", "pat-token");
        GitHubServerConfig.DescriptorImpl descriptor =
                j.jenkins.getDescriptorByType(GitHubServerConfig.DescriptorImpl.class);

        FormValidation validation;
        try (ACLContext ignored = ACL.as2(ACL.SYSTEM2)) {
            validation = descriptor.doVerifyCredentials(attackerUrl, "pat");
        }

        assertThat(validation.getMessage(), validation.kind, equalTo(FormValidation.Kind.OK));
        assertThat(validation.getMessage(), containsString("Credentials verified for user alice"));
        assertThat(attackerServlet.userRequests, greaterThan(0));
    }

    @Test
    void shouldVerifyGitHubAppWithoutUserEndpoint() throws Exception {
        CredentialsStore store = CredentialsProvider.lookupStores(j.jenkins).iterator().next();
        store.addCredentials(Domain.global(), new TestGitHubAppCredentials("github-app", "installation-token"));
        GitHubServerConfig.DescriptorImpl descriptor =
                j.jenkins.getDescriptorByType(GitHubServerConfig.DescriptorImpl.class);

        FormValidation validation;
        try (ACLContext ignored = ACL.as2(ACL.SYSTEM2)) {
            validation = descriptor.doVerifyCredentials(attackerUrl, "github-app");
        }

        assertThat(validation.getMessage(), validation.kind, equalTo(FormValidation.Kind.OK));
        assertThat(validation.getMessage(), containsString("Credentials verified, rate limit:"));
        assertThat(attackerServlet.userRequests, equalTo(0));
    }

    @Test
    void shouldRejectBlankPat() throws Exception {
        setupCredentials("blank-pat", "");
        GitHubServerConfig.DescriptorImpl descriptor =
                j.jenkins.getDescriptorByType(GitHubServerConfig.DescriptorImpl.class);

        FormValidation validation;
        try (ACLContext ignored = ACL.as2(ACL.SYSTEM2)) {
            validation = descriptor.doVerifyCredentials(attackerUrl, "blank-pat");
        }

        assertThat(validation.kind, equalTo(FormValidation.Kind.ERROR));
        assertThat(validation.getMessage(), containsString("Failed to validate the account"));
        assertThat(attackerServlet.userRequests, equalTo(0));
    }

    @Test
    void shouldRejectInvalidPat() throws Exception {
        setupCredentials("invalid-pat", "pat-token");
        attackerServlet.rejectUser = true;
        GitHubServerConfig.DescriptorImpl descriptor =
                j.jenkins.getDescriptorByType(GitHubServerConfig.DescriptorImpl.class);

        FormValidation validation;
        try (ACLContext ignored = ACL.as2(ACL.SYSTEM2)) {
            validation = descriptor.doVerifyCredentials(attackerUrl, "invalid-pat");
        }

        assertThat(validation.kind, equalTo(FormValidation.Kind.ERROR));
        assertThat(validation.getMessage(), containsString("Failed to validate the account"));
        assertThat(attackerServlet.userRequests, greaterThan(0));
    }

    private void setupCredentials(String credentialId, String secret) throws Exception {
        CredentialsStore store = CredentialsProvider.lookupStores(j.jenkins).iterator().next();
        // currently not required to follow the UI restriction in terms of path constraint when hitting directly the URL
        Domain domain = Domain.global();
        Credentials credentials = new StringCredentialsImpl(CredentialsScope.GLOBAL, credentialId, "", Secret.fromString(secret));
        store.addCredentials(domain, credentials);
    }

    private static class AttackerServlet implements HttpHandler {

        public String secretCreds;
        private int userRequests;
        private boolean rejectUser;

        @Override
        public void handle(HttpExchange he) throws IOException {
            if (!"GET".equals(he.getRequestMethod())) {
                he.sendResponseHeaders(HttpURLConnection.HTTP_BAD_METHOD, -1);
            } else if ("/user".equals(he.getRequestURI().getPath())) {
                this.onUser(he);
            } else {
                this.onRateLimit(he);
            }
        }

        private void onUser(HttpExchange he) throws IOException {
            secretCreds = he.getRequestHeaders().getFirst("Authorization");
            userRequests++;
            if (rejectUser) {
                he.sendResponseHeaders(HttpURLConnection.HTTP_UNAUTHORIZED, -1);
                return;
            }
            HashMap<String, Object> responseData = new HashMap<>();
            responseData.put("login", "alice");
            writeJson(he, responseData);
        }

        private void onRateLimit(HttpExchange he) throws IOException {
            secretCreds = he.getRequestHeaders().getFirst("Authorization");
            HashMap<String, Object> rate = new HashMap<>();
            rate.put("limit", 5000);
            rate.put("remaining", 4999);
            rate.put("reset", System.currentTimeMillis() / 1000 + 3600);
            HashMap<String, Object> resources = new HashMap<>();
            resources.put("core", rate);
            resources.put("search", rate);
            resources.put("graphql", rate);
            resources.put("integration_manifest", rate);
            HashMap<String, Object> responseData = new HashMap<>();
            responseData.put("resources", resources);
            responseData.put("rate", rate);
            writeJson(he, responseData);
        }

        private void writeJson(HttpExchange he, HashMap<String, Object> responseData) throws IOException {
            String response = JSONObject.fromObject(responseData).toString();
            byte[] body = response.getBytes(StandardCharsets.UTF_8);
            he.sendResponseHeaders(HttpURLConnection.HTTP_OK, body.length);
            try (OutputStream os = he.getResponseBody()) {
                os.write(body);
            }
        }
    }

    private static class TestGitHubAppCredentials extends GitHubAppCredentials {
        private final Secret token;

        TestGitHubAppCredentials(String id, String token) {
            super(CredentialsScope.GLOBAL, id, "", "app-id", Secret.fromString("private-key"));
            this.token = Secret.fromString(token);
        }

        @Override
        public Secret getPassword() {
            return token;
        }
    }
}
