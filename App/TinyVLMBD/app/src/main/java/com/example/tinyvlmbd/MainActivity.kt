package com.example.tinyvlmbd

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.tinyvlmbd.ui.DocumentScreen
import com.example.tinyvlmbd.ui.DocumentViewModel
import com.example.tinyvlmbd.ui.LibraryScreen
import com.example.tinyvlmbd.ui.LibraryViewModel
import com.example.tinyvlmbd.ui.ModelSetupScreen
import com.example.tinyvlmbd.ui.ModelSetupViewModel
import com.example.tinyvlmbd.ui.SetupScreen
import com.example.tinyvlmbd.ui.theme.TinyVlmTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { TinyVlmTheme { AppNav(application as TinyVlmApp) } }
    }
}

@Composable
private inline fun <reified VM : ViewModel> appViewModel(key: String? = null, crossinline make: () -> VM): VM =
    viewModel(key = key, factory = viewModelFactory { initializer { make() } })

@Composable
fun AppNav(app: TinyVlmApp) {
    val nav = rememberNavController()
    // First launch (no model yet): show the one-tap model download screen.
    // First launch: offer the one-time on-device model download (the app already works online meanwhile).
    val start = remember {
        val offer = com.example.tinyvlmbd.model.ModelSource.configured && !app.downloader.hasModel() && !app.settings.setupSkipped
        if (offer) "setup" else "library"
    }
    val openModel = { nav.navigate("model") }
    NavHost(navController = nav, startDestination = start) {
        composable("setup") {
            SetupScreen(
                app = app,
                onFinished = {
                    if (!nav.popBackStack("library", inclusive = false)) {
                        nav.navigate("library") { popUpTo("setup") { inclusive = true } }
                    }
                },
                openManualImport = { nav.navigate("model") },
            )
        }
        composable("library") {
            LibraryScreen(
                vm = appViewModel { LibraryViewModel(app) },
                openDocument = { nav.navigate("doc/$it") },
                openModelSetup = openModel,
            )
        }
        composable("doc/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { entry ->
            val id = entry.arguments!!.getLong("id")
            DocumentScreen(
                vm = appViewModel(key = "doc$id") { DocumentViewModel(app, id) },
                back = { nav.popBackStack() },
                openModelSetup = openModel,
            )
        }
        composable("model") {
            ModelSetupScreen(vm = appViewModel { ModelSetupViewModel(app) }, back = { nav.popBackStack() })
        }
    }
}
