package de.ble1st.dateimanager.ui.nav

import android.util.Log
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.window.core.layout.WindowSizeClass
import de.ble1st.dateimanager.R
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import de.ble1st.dateimanager.data.ViewerType
import de.ble1st.dateimanager.data.viewerType
import de.ble1st.dateimanager.ui.browser.BrowserScreen
import de.ble1st.dateimanager.ui.browser.BrowserViewModel
import de.ble1st.dateimanager.ui.settings.LizenzScreen
import de.ble1st.dateimanager.ui.settings.SettingsScreen
import de.ble1st.dateimanager.ui.settings.SettingsViewModel
import de.ble1st.dateimanager.ui.trash.TrashScreen
import de.ble1st.dateimanager.ui.trash.TrashViewModel
import de.ble1st.dateimanager.ui.viewer.ImageViewerScreen
import de.ble1st.dateimanager.ui.viewer.TextEditorScreen
import de.ble1st.dateimanager.ui.viewer.TextEditorViewModel
import de.ble1st.dateimanager.ui.viewer.VideoPlayerScreen
import de.ble1st.dateimanager.ui.webdav.WebDavScreen
import de.ble1st.dateimanager.ui.webdav.WebDavViewModel
import java.io.File
import java.net.URLDecoder
import java.net.URLEncoder

private object Routes {
    const val BROWSER = "browser"
    const val TRASH = "trash"
    const val WEBDAV = "webdav"
    const val SETTINGS = "settings"
    const val LIZENZEN = "lizenzen"
    const val TEXT_EDITOR = "textEditor/{path}"
    const val IMAGE = "image/{path}"
    const val VIDEO = "video/{path}"
}

private fun encodePath(path: String) = URLEncoder.encode(path, "UTF-8")
private fun decodePath(encoded: String) = URLDecoder.decode(encoded, "UTF-8")
private const val TAG = "AppNavHost"

private val pathArgument = listOf(navArgument("path") { type = NavType.StringType })

@Composable
fun AppNavHost() {
    val navController = rememberNavController()
    NavHost(navController = navController, startDestination = Routes.BROWSER) {
        composable(Routes.BROWSER) {
            val viewModel: BrowserViewModel = viewModel()
            // Auf breiten Fenstern (Tablet, Foldable aufgeklappt, Desktop-Fenster) öffnen
            // Betrachter rechts neben der Liste statt als eigener Bildschirm (Audit A1).
            val expanded = currentWindowAdaptiveInfo().windowSizeClass
                .isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_EXPANDED_LOWER_BOUND)
            var detailPath by rememberSaveable { mutableStateOf<String?>(null) }
            LaunchedEffect(expanded) {
                Log.d(TAG, "Fensterbreite expanded=$expanded, Detailpfad=$detailPath")
                // Beim Schrumpfen auf Handybreite verschwindet der Detailbereich; die Liste bleibt.
                if (!expanded) detailPath = null
            }
            val browser: @Composable (Modifier) -> Unit = { modifier ->
                Box(modifier) {
                    BrowserScreen(
                        viewModel = viewModel,
                        onOpenTrash = { navController.navigate(Routes.TRASH) },
                        onOpenSharing = { navController.navigate(Routes.WEBDAV) },
                        onOpenSettings = { navController.navigate(Routes.SETTINGS) },
                        onOpenViewer = { entry ->
                            if (expanded && entry.viewerType != null) {
                                Log.d(TAG, "Öffne im Detailbereich: ${entry.file.absolutePath}")
                                detailPath = entry.file.absolutePath
                                return@BrowserScreen
                            }
                            val encoded = encodePath(entry.file.absolutePath)
                            when (entry.viewerType) {
                                ViewerType.TEXT -> navController.navigate("textEditor/$encoded")
                                ViewerType.IMAGE -> navController.navigate("image/$encoded")
                                ViewerType.VIDEO -> navController.navigate("video/$encoded")
                                null -> Unit
                            }
                        },
                    )
                }
            }
            if (!expanded) {
                browser(Modifier.fillMaxSize())
            } else {
                Row(Modifier.fillMaxSize()) {
                    browser(Modifier.weight(0.45f).fillMaxHeight())
                    VerticalDivider()
                    Box(Modifier.weight(0.55f).fillMaxHeight()) {
                        val path = detailPath
                        if (path == null) {
                            DetailPlaceholder()
                        } else {
                            key(path) { ViewerPane(path = path, onClose = { detailPath = null }) }
                        }
                    }
                }
            }
        }
        composable(Routes.TRASH) {
            val viewModel: TrashViewModel = viewModel()
            TrashScreen(viewModel = viewModel, onBack = { navController.popBackStack() })
        }
        composable(Routes.WEBDAV) {
            val viewModel: WebDavViewModel = viewModel()
            WebDavScreen(viewModel = viewModel, onBack = { navController.popBackStack() })
        }
        composable(Routes.SETTINGS) {
            val viewModel: SettingsViewModel = viewModel()
            SettingsScreen(
                viewModel = viewModel,
                onBack = { navController.popBackStack() },
                onOpenLizenzen = { navController.navigate(Routes.LIZENZEN) },
            )
        }
        composable(Routes.LIZENZEN) {
            LizenzScreen(onBack = { navController.popBackStack() })
        }
        composable(route = Routes.TEXT_EDITOR, arguments = pathArgument) { entry ->
            val path = decodePath(entry.arguments?.getString("path").orEmpty())
            val viewModel: TextEditorViewModel = viewModel()
            TextEditorScreen(path = path, title = File(path).name, viewModel = viewModel, onBack = { navController.popBackStack() })
        }
        composable(route = Routes.IMAGE, arguments = pathArgument) { entry ->
            val path = decodePath(entry.arguments?.getString("path").orEmpty())
            ImageViewerScreen(path = path, title = File(path).name, onBack = { navController.popBackStack() })
        }
        composable(route = Routes.VIDEO, arguments = pathArgument) { entry ->
            val path = decodePath(entry.arguments?.getString("path").orEmpty())
            VideoPlayerScreen(path = path, title = File(path).name, onBack = { navController.popBackStack() })
        }
    }
}

/** Betrachter im rechten Bereich; die Art richtet sich wie beim Navigieren nach der Dateiendung. */
@Composable
private fun ViewerPane(path: String, onClose: () -> Unit) {
    val file = File(path)
    when (ViewerType.fromExtension(file.extension)) {
        ViewerType.TEXT -> {
            // Eigenes ViewModel pro Datei, damit ungespeicherte Änderungen beim Wechsel nicht vermischt werden.
            val viewModel: TextEditorViewModel = viewModel(key = "editor:$path")
            TextEditorScreen(path = path, title = file.name, viewModel = viewModel, onBack = onClose)
        }
        ViewerType.IMAGE -> ImageViewerScreen(path = path, title = file.name, onBack = onClose)
        ViewerType.VIDEO -> VideoPlayerScreen(path = path, title = file.name, onBack = onClose)
        null -> DetailPlaceholder()
    }
}

@Composable
private fun DetailPlaceholder() {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxSize()) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize().padding(32.dp)) {
            Text(
                stringResource(R.string.browser_detail_placeholder),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyLarge,
            )
        }
    }
}
