package dev.graft.app

import dev.graft.app.ai.GitHubTools
import dev.graft.app.ai.RepoBridge
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentSafetyTest {
    @Test
    fun `git approval classifier distinguishes inspection from mutation`() {
        assertFalse(RepoBridge.requiresApproval("git status"))
        assertFalse(RepoBridge.requiresApproval("log -5"))
        assertFalse(RepoBridge.requiresApproval("tag -l"))
        assertTrue(RepoBridge.requiresApproval("tag -d v1.4.0"))
        assertTrue(RepoBridge.requiresApproval("push origin v1.4.0"))
        assertTrue(RepoBridge.requiresApproval("commit -m release"))
        assertTrue(RepoBridge.requiresApproval("branch -D old-branch"))
    }

    @Test
    fun `github mutation tools share the approval classification`() {
        assertFalse(GitHubTools.requiresApproval("list_pull_requests"))
        assertFalse(GitHubTools.requiresApproval("list_workflow_runs"))
        assertTrue(GitHubTools.requiresApproval("create_pull_request"))
        assertTrue(GitHubTools.requiresApproval("merge_pull_request"))
        assertTrue(GitHubTools.requiresApproval("create_release"))
        assertTrue(GitHubTools.requiresApproval("run_workflow"))
    }
}
