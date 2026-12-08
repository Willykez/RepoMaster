package dev.graft.app.ai

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.graft.app.App
import dev.graft.app.ai.ui.theme.NexusForgeTheme
import dev.graft.app.ai.viewmodel.AppViewModel
import dev.graft.app.data.GitIdentityPrefs
import dev.graft.app.git.GitConsoleInterpreter
import dev.graft.app.git.GitEngine
import dev.graft.app.git.GitResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The Nexus Forge agent, full screen, working on the folder of one RepoMaster repository. */
@Composable
fun AiAgentScreen(repoId: Long, onClose: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as App
    val vm: AppViewModel = viewModel()
    LaunchedEffect(repoId) {
        val repo = withContext(Dispatchers.IO) { app.repoRepository.getById(repoId) } ?: return@LaunchedEffect
        val credential = if (repo.credentialId != 0L) app.credentialRepository.getById(repo.credentialId) else null
        vm.openLocalRepo(repo.name, repo.fullSavePath)
        RepoBridge.git = { command ->
            when (val opened = GitEngine.openRepo(repo.fullSavePath)) {
                is GitResult.Error -> "Error: ${opened.message}"
                is GitResult.Success -> GitConsoleInterpreter.run(
                    opened.data, credential, GitIdentityPrefs.currentName(context), GitIdentityPrefs.currentEmail(context), command,
                ).ifBlank { "(done)" }
            }
        }
        RepoBridge.buildErrors = { RepoBridge.errorsOfLatestFailedBuild(repo.cloneUrl, credential?.token) }
    }
    DisposableEffect(Unit) { onDispose { RepoBridge.git = null; RepoBridge.buildErrors = null } }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        NexusForgeTheme { NexusForgeApp(vm) }
    }
}
