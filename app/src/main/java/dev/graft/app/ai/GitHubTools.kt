package dev.graft.app.ai

import dev.graft.app.data.github.GitHubApi
import dev.graft.app.data.github.GitHubResult
import org.json.JSONArray
import org.json.JSONObject

/**
 * The GitHub side of the agent: pull requests, builds and releases, through the GitHub API with the
 * saved credential. The model never sees the token. The application injects approved=true only
 * after the user approves the exact operation and arguments.
 */
object GitHubTools {
    class Ctx(val full: String, val token: String) { var defaultBranch: String? = null }
    class Spec(val name: String, val description: String, val params: List<Triple<String, String, Boolean>>, val mutating: Boolean)

    @Volatile var ctx: Ctx? = null

    val specs = listOf(
        Spec("list_pull_requests", "List pull requests.", listOf(Triple("state", "open, closed or all (default open)", false)), false),
        Spec("get_pull_request", "Details and changed files of one pull request.", listOf(Triple("number", "Pull request number", true)), false),
        Spec("create_pull_request", "Open a pull request from a branch.", listOf(
            Triple("title", "Title", true), Triple("head", "Branch that has the changes", true),
            Triple("base", "Branch to merge into (default: the default branch)", false), Triple("body", "Description in Markdown", false)), true),
        Spec("merge_pull_request", "Merge a pull request.", listOf(Triple("number", "Pull request number", true), Triple("method", "merge, squash or rebase", false)), true),
        Spec("list_workflow_runs", "Recent GitHub Actions runs and their status.", listOf(Triple("branch", "Only this branch", false)), false),
        Spec("rerun_failed_jobs", "Re-run only the failed jobs of a run (default: the latest failed run).", listOf(Triple("run_id", "Run id", false)), true),
        Spec("run_workflow", "Start a workflow that allows manual runs (workflow_dispatch).", listOf(
            Triple("workflow", "Workflow file name, for example build.yml", true), Triple("ref", "Branch or tag (default: the default branch)", false)), true),
        Spec("list_releases", "The latest releases.", emptyList(), false),
        Spec("generate_release_notes", "Draft release notes from the commits since the previous release.", listOf(
            Triple("tag", "The new tag name", true), Triple("previous_tag", "Previous tag (default: automatic)", false)), false),
        Spec("create_release", "Create a GitHub release for a tag. The tag is created if it doesn't exist.", listOf(
            Triple("tag", "Tag name", true), Triple("name", "Release title", false), Triple("body", "Release notes in Markdown", false),
            Triple("target", "Branch or commit for a new tag", false), Triple("draft", "true to save as a draft", false), Triple("prerelease", "true for a pre-release", false)), true),
    )
    val names = specs.map { it.name }.toSet()
    fun requiresApproval(name: String): Boolean = specs.any { it.name == name && it.mutating }
    private val mutating = specs.filter { it.mutating }.map { it.name }.toSet()

    private suspend fun call(c: Ctx, method: String, path: String, body: JSONObject? = null): Pair<Boolean, String> =
        when (val r = GitHubApi.http("https://api.github.com/repos/${c.full}$path", method, c.token, body?.toString())) {
            is GitHubResult.Success -> true to r.data
            is GitHubResult.Error -> {
                val lower = r.message.lowercase()
                val category = when {
                    "rate limit" in lower || "api rate limit" in lower -> "RATE_LIMIT"
                    "bad credentials" in lower || "authentication" in lower || "401" in lower -> "AUTH_INVALID"
                    "resource not accessible" in lower || "forbidden" in lower || "403" in lower -> "PERMISSION_DENIED"
                    else -> "GITHUB_API"
                }
                val guidance = when (category) {
                    "AUTH_INVALID" -> " The saved Classic PAT may be revoked, expired, or copied incorrectly; update the repository credential."
                    "PERMISSION_DENIED" -> " For a Classic PAT, verify the repo scope; Actions workflow dispatch may additionally require the workflow scope. Organization SSO authorization may also be required."
                    "RATE_LIMIT" -> " Wait for the GitHub API rate-limit window to reset before retrying."
                    else -> ""
                }
                false to "ERROR[$category]: ${r.message}$guidance"
            }
        }

    private suspend fun defaultBranch(c: Ctx): String =
        c.defaultBranch ?: call(c, "GET", "").let { (ok, d) -> if (ok) runCatching { JSONObject(d).getString("default_branch") }.getOrNull() else null }
            .also { c.defaultBranch = it } ?: "main"

    private fun lines(data: String, each: (JSONObject) -> String): String =
        runCatching { JSONArray(data).let { a -> (0 until a.length()).joinToString("\n") { each(a.getJSONObject(it)) } } }.getOrElse { "Couldn't read GitHub's answer" }.ifBlank { "(none)" }

    suspend fun run(name: String, a: JSONObject): String {
        val c = ctx ?: return "ERROR[AUTH_MISSING]: this repository is not connected to GitHub or has no saved credential"
        if (c.token.isBlank()) return "ERROR[AUTH_MISSING]: the selected repository credential is empty"
        if (name in mutating && !a.optString("approved").equals("true", true))
            return "ERROR[APPROVAL_REQUIRED]: $name changes GitHub state; the app must obtain explicit approval before execution."
        return try {
            when (name) {
                "list_pull_requests" -> call(c, "GET", "/pulls?state=${a.optString("state", "open")}&per_page=20").let { (ok, d) ->
                    if (!ok) d else lines(d) { "#${it.getInt("number")} ${it.getString("title")}  (${it.getJSONObject("head").getString("ref")} → ${it.getJSONObject("base").getString("ref")}, ${it.getString("state")})" }
                }
                "get_pull_request" -> {
                    val n = a.getInt("number")
                    val (ok, d) = call(c, "GET", "/pulls/$n"); if (!ok) return d
                    val pr = JSONObject(d)
                    val files = call(c, "GET", "/pulls/$n/files?per_page=40").let { (o, f) -> if (o) lines(f) { "${it.getString("filename")} +${it.getInt("additions")} -${it.getInt("deletions")}" } else f }
                    "#$n ${pr.getString("title")} (${pr.getString("state")}, mergeable=${pr.opt("mergeable")})\n${pr.optString("body").take(600)}\n\nChanged files:\n$files"
                }
                "create_pull_request" -> call(c, "POST", "/pulls", JSONObject().put("title", a.getString("title")).put("head", a.getString("head"))
                    .put("base", a.optString("base").ifBlank { defaultBranch(c) }).put("body", a.optString("body"))).let { (ok, d) ->
                    if (ok) JSONObject(d).let { "Opened #${it.getInt("number")}: ${it.getString("html_url")}" } else d
                }
                "merge_pull_request" -> call(c, "PUT", "/pulls/${a.getInt("number")}/merge", JSONObject().put("merge_method", a.optString("method", "merge"))).let { (ok, d) ->
                    if (ok) "Merged: " + runCatching { JSONObject(d).getString("message") }.getOrDefault("done") else d
                }
                "list_workflow_runs" -> call(c, "GET", "/actions/runs?per_page=10" + a.optString("branch").takeIf { it.isNotBlank() }.let { if (it == null) "" else "&branch=$it" }).let { (ok, d) ->
                    if (!ok) d else runCatching { JSONObject(d).getJSONArray("workflow_runs") }.map { arr ->
                        (0 until arr.length()).joinToString("\n") { arr.getJSONObject(it).let { r -> "${r.getLong("id")}  ${r.optString("conclusion").ifBlank { r.getString("status") }}  ${r.getString("head_branch")}  ${r.optString("display_title").take(60)}" } }
                    }.getOrDefault("Couldn't read GitHub's answer")
                }
                "rerun_failed_jobs" -> {
                    val id = a.optString("run_id").toLongOrNull() ?: call(c, "GET", "/actions/runs?status=failure&per_page=1").let { (ok, d) ->
                        if (ok) runCatching { JSONObject(d).getJSONArray("workflow_runs").getJSONObject(0).getLong("id") }.getOrNull() else null
                    } ?: return "No failed run found"
                    call(c, "POST", "/actions/runs/$id/rerun-failed-jobs").let { (ok, d) -> if (ok) "Re-running the failed jobs of run $id. Check progress with list_workflow_runs." else d }
                }
                "run_workflow" -> call(c, "POST", "/actions/workflows/${a.getString("workflow")}/dispatches", JSONObject().put("ref", a.optString("ref").ifBlank { defaultBranch(c) }))
                    .let { (ok, d) -> if (ok) "Workflow started. Check progress with list_workflow_runs." else d }
                "list_releases" -> call(c, "GET", "/releases?per_page=8").let { (ok, d) ->
                    if (!ok) d else lines(d) { "${it.getString("tag_name")}  ${it.optString("name")}  ${it.optString("published_at").take(10)}" + (if (it.optBoolean("draft")) "  draft" else "") + (if (it.optBoolean("prerelease")) "  pre-release" else "") }
                }
                "generate_release_notes" -> call(c, "POST", "/releases/generate-notes", JSONObject().put("tag_name", a.getString("tag")).apply {
                    a.optString("previous_tag").takeIf { it.isNotBlank() }?.let { put("previous_tag_name", it) }
                }).let { (ok, d) -> if (ok) JSONObject(d).let { "# ${it.optString("name")}\n\n${it.optString("body")}" } else d }
                "create_release" -> {
                    val tag = a.getString("tag")
                    val (created, body) = call(c, "POST", "/releases", JSONObject().put("tag_name", tag).put("name", a.optString("name").ifBlank { tag })
                        .put("body", a.optString("body")).put("draft", a.optString("draft").equals("true", true)).put("prerelease", a.optString("prerelease").equals("true", true))
                        .apply { a.optString("target").takeIf { it.isNotBlank() }?.let { put("target_commitish", it) } })
                    if (!created) body else {
                        val release = JSONObject(body)
                        val (releaseVerified, releaseBody) = call(c, "GET", "/releases/tags/${java.net.URLEncoder.encode(tag, "UTF-8")}")
                        val (tagVerified, tagBody) = call(c, "GET", "/git/ref/tags/${java.net.URLEncoder.encode(tag, "UTF-8")}")
                        if (!releaseVerified) "ERROR[VERIFY_RELEASE_FAILED]: release creation returned success, but lookup failed: $releaseBody"
                        else if (!tagVerified) "ERROR[VERIFY_TAG_FAILED]: release exists, but GitHub tag ref verification failed: $tagBody"
                        else {
                            val verifiedRelease = JSONObject(releaseBody)
                            val verifiedTag = JSONObject(tagBody)
                            "Created and verified GitHub release: ${verifiedRelease.optString("html_url", release.optString("html_url"))}\n" +
                                "Release ID: ${verifiedRelease.optLong("id")}\nTag: ${verifiedRelease.optString("tag_name")} (ref ${verifiedTag.optJSONObject("object")?.optString("sha") ?: "verified"})"
                        }
                    }
                }
                else -> "Unknown tool"
            }
        } catch (e: Exception) { "Error: ${e.message}" }
    }
}
