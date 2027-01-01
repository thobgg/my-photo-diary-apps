package de.bgghome.mpd.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import de.bgghome.mpd.AppViewModel
import de.bgghome.mpd.loadLocalMedia

@Composable
actual fun GeraetefotosAnfordern(vm: AppViewModel) {
    val mediaContext = LocalContext.current
    val mediaPermissions = remember {
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            arrayOf(
                android.Manifest.permission.READ_MEDIA_IMAGES,
                android.Manifest.permission.READ_MEDIA_VIDEO,
            )
        } else {
            arrayOf(android.Manifest.permission.READ_EXTERNAL_STORAGE)
        }
    }
    val mediaLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants -> if (mediaPermissions.any { grants[it] == true }) vm.loadLocalMedia() }
    LaunchedEffect(Unit) {
        val granted = mediaPermissions.all {
            androidx.core.content.ContextCompat.checkSelfPermission(mediaContext, it) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
        }
        // Das Recht auf den Aufnahmeort (Originalzugriff) wird mit
        // angefragt. Wer die Mediathek schon freigegeben hat, wird nur
        // danach gefragt, einmal je App-Start.
        val ort = de.bgghome.mpd.data.Originalzugriff.RECHTE
        val ortFehlt = !de.bgghome.mpd.data.Originalzugriff.erlaubt(mediaContext)
        when {
            granted -> {
                vm.loadLocalMedia()
                if (ortFehlt && !vm.localMediaAsked) {
                    vm.localMediaAsked = true
                    mediaLauncher.launch(ort)
                }
            }
            !vm.localMediaAsked -> {
                vm.localMediaAsked = true
                mediaLauncher.launch(mediaPermissions + ort)
            }
        }
    }
}
