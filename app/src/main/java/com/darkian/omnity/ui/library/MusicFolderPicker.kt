package com.darkian.omnity.ui.library

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import com.darkian.omnity.data.local.MusicFolder
import com.darkian.omnity.data.settings.AppSettings

/**
 * Opens Android's folder picker; the folder chosen there becomes the only place the phone's
 * songs are read from (with its subfolders), so the app needs no access to every audio file.
 */
@Composable
fun rememberMusicFolderPicker(onPicked: () -> Unit = {}): () -> Unit {
    val context = LocalContext.current
    var showWriteChoice by remember { mutableStateOf(false) }
    var allowTagWrites by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree != null) {
            // Kept only once Android lets the app go on reading it; otherwise the folder used
            // before (if any) stays, and the user is told why nothing changed.
            if (MusicFolder.use(context, tree, allowTagWrites)) onPicked()
            else com.darkian.omnity.data.Pills.error(com.darkian.omnity.i18n.Tr.t("Omnity couldn't keep access to that folder. Try picking it again, or pick another one."))
        }
    }
    if (showWriteChoice) {
        AlertDialog(
            onDismissRequest = { showWriteChoice = false },
            title = { Text("Choose music folder access") },
            text = { Text("Omnity can read your music folder, or you can also allow it to write missing tags into supported audio files. Tag writing only runs after a staged copy passes validation.") },
            confirmButton = {
                TextButton(onClick = {
                    allowTagWrites = true
                    showWriteChoice = false
                    runCatching { launcher.launch(AppSettings.library.value.localTree?.let(android.net.Uri::parse)) }
                        .onFailure { com.darkian.omnity.data.Pills.info(com.darkian.omnity.i18n.Tr.t("This phone has no folder picker")) }
                }) { Text("Allow tag writing") }
            },
            dismissButton = {
                TextButton(onClick = {
                    allowTagWrites = false
                    showWriteChoice = false
                    runCatching { launcher.launch(AppSettings.library.value.localTree?.let(android.net.Uri::parse)) }
                        .onFailure { com.darkian.omnity.data.Pills.info(com.darkian.omnity.i18n.Tr.t("This phone has no folder picker")) }
                }) { Text("Read only") }
            },
        )
    }
    return {
        // Opens where the folder picked last time is, if there is one.
        showWriteChoice = true
    }
}
