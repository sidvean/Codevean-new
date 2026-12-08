package com.sidvean.codevean.core.data.remote

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubCodespacesUrlTest {

    @Test
    fun `trusted codespace url accepts github and github dev https hosts`() {
        assertTrue(GitHubApiClient.isTrustedCodespaceUrl("https://github.com/codespaces/my-space-123"))
        assertTrue(GitHubApiClient.isTrustedCodespaceUrl("https://my-space-123.github.dev/"))
        assertTrue(GitHubApiClient.isTrustedCodespaceUrl("https://my-space-123-8080.app.github.dev"))
    }

    @Test
    fun `trusted codespace url rejects non https and untrusted domains`() {
        assertFalse(GitHubApiClient.isTrustedCodespaceUrl("http://my-space-123.github.dev/"))
        assertFalse(GitHubApiClient.isTrustedCodespaceUrl("https://evilgithub.dev/"))
        assertFalse(GitHubApiClient.isTrustedCodespaceUrl("file:///data/local/tmp"))
        assertFalse(GitHubApiClient.isTrustedCodespaceUrl(""))
    }

    @Test
    fun `allowed codespace webview url accepts github login and sso redirect hosts`() {
        assertTrue(GitHubApiClient.isAllowedCodespaceWebViewUrl("https://github.com/login"))
        assertTrue(GitHubApiClient.isAllowedCodespaceWebViewUrl("https://github.com/sessions/two-factor"))
        assertTrue(GitHubApiClient.isAllowedCodespaceWebViewUrl("https://login.microsoftonline.com/common/oauth2"))
        assertTrue(GitHubApiClient.isAllowedCodespaceWebViewUrl("https://assets.vscode-cdn.net/workbench.js"))
        assertTrue(GitHubApiClient.isAllowedCodespaceWebViewUrl("https://my-space.github.dev/?vscode-coi="))
        assertFalse(GitHubApiClient.isAllowedCodespaceWebViewUrl("http://github.com/login"))
        assertFalse(GitHubApiClient.isAllowedCodespaceWebViewUrl("https://example.com/phish"))
    }
}
