package de.ble1st.dateimanager.ui.nav

import androidx.compose.runtime.Composable
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import de.ble1st.dateimanager.ui.browser.BrowserScreen
import de.ble1st.dateimanager.ui.browser.BrowserViewModel
import de.ble1st.dateimanager.ui.trash.TrashScreen
import de.ble1st.dateimanager.ui.trash.TrashViewModel
import de.ble1st.dateimanager.ui.webdav.WebDavScreen
import de.ble1st.dateimanager.ui.webdav.WebDavViewModel

private object Routes {
    const val BROWSER = "browser"
    const val TRASH = "trash"
    const val WEBDAV = "webdav"
}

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
    }
}
