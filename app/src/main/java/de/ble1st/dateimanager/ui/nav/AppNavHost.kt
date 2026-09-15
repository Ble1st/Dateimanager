package de.ble1st.dateimanager.ui.nav

import androidx.compose.runtime.Composable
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
    const val TEXT_EDITOR = "textEditor/{path}"
    const val IMAGE = "image/{path}"
    const val VIDEO = "video/{path}"
}

private fun encodePath(path: String) = URLEncoder.encode(path, "UTF-8")
private fun decodePath(encoded: String) = URLDecoder.decode(encoded, "UTF-8")
private val pathArgument = listOf(navArgument("path") { type = NavType.StringType })

@Composable
fun AppNavHost() {
    val navController = rememberNavController()
    NavHost(navController = navController, startDestination = Routes.BROWSER) {
        composable(Routes.BROWSER) {
            val viewModel: BrowserViewModel = viewModel()
            BrowserScreen(
                viewModel = viewModel,
                onOpenTrash = { navController.navigate(Routes.TRASH) },
                onOpenSharing = { navController.navigate(Routes.WEBDAV) },
                onOpenSettings = { navController.navigate(Routes.SETTINGS) },
                onOpenViewer = { entry ->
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
            SettingsScreen(viewModel = viewModel, onBack = { navController.popBackStack() })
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
