package com.ttsaudiobook.app.ui.navigation

import androidx.compose.runtime.Composable
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.ttsaudiobook.app.AppContainer
import com.ttsaudiobook.app.ui.library.LibraryScreen
import com.ttsaudiobook.app.ui.library.LibraryViewModel
import com.ttsaudiobook.app.ui.reader.ReaderScreen
import com.ttsaudiobook.app.ui.reader.ReaderViewModel
import com.ttsaudiobook.app.ui.settings.SettingsScreen
import com.ttsaudiobook.app.ui.settings.SettingsViewModel
import java.net.URLDecoder
import java.net.URLEncoder

@Composable
fun AppNavGraph(container: AppContainer) {
    val navController = rememberNavController()

    NavHost(navController = navController, startDestination = "library") {
        composable("library") {
            val vm: LibraryViewModel = viewModel(
                factory = LibraryViewModel.Factory(
                    bookRepository = container.bookRepository,
                    playbackManager = container.playbackManager
                )
            )
            LibraryScreen(
                viewModel = vm,
                onOpenBook = { bookId ->
                    val encoded = URLEncoder.encode(bookId, "UTF-8")
                    navController.navigate("reader/$encoded")
                },
                onOpenSettings = {
                    navController.navigate("settings")
                }
            )
        }

        composable(
            route = "reader/{bookId}",
            arguments = listOf(navArgument("bookId") { type = NavType.StringType })
        ) { backStackEntry ->
            val rawId = backStackEntry.arguments?.getString("bookId").orEmpty()
            val bookId = URLDecoder.decode(rawId, "UTF-8")
            val vm: ReaderViewModel = viewModel(
                key = "reader_$bookId",
                factory = ReaderViewModel.Factory(
                    bookId = bookId,
                    bookRepository = container.bookRepository,
                    prefsRepository = container.prefsRepository,
                    edgeTtsClient = container.edgeTtsClient,
                    playbackManager = container.playbackManager
                )
            )
            ReaderScreen(
                viewModel = vm,
                onBack = { navController.popBackStack() }
            )
        }

        composable("settings") {
            val vm: SettingsViewModel = viewModel(
                factory = SettingsViewModel.Factory(
                    prefsRepository = container.prefsRepository,
                    audioCache = container.audioCache,
                    edgeTtsClient = container.edgeTtsClient
                )
            )
            SettingsScreen(
                viewModel = vm,
                onBack = { navController.popBackStack() }
            )
        }
    }
}
