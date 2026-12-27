package com.amadeus.kurisu.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.amadeus.kurisu.assets.AssetImporter
import com.amadeus.kurisu.assets.AssetRepository
import com.amadeus.kurisu.assets.KurisuFrameCache
import com.amadeus.kurisu.core.security.BiometricAuthManager
import com.amadeus.kurisu.quicktiles.AmadeusQuickTileService
import com.amadeus.kurisu.telephony.SpamBlacklistRepository
import com.amadeus.kurisu.ui.screens.call.KurisuCallScreen
import com.amadeus.kurisu.ui.screens.main.MainScreen
import com.amadeus.kurisu.ui.screens.main.MainViewModel
import com.amadeus.kurisu.ui.screens.notes.MyNotesScreen
import com.amadeus.kurisu.ui.screens.onboarding.OnboardingSetupScreen
import com.amadeus.kurisu.ui.screens.permissions.PermissionsAndBlacklistScreen
import com.amadeus.kurisu.ui.screens.splash.SplashScreen
import com.amadeus.kurisu.ui.theme.AmadeusTheme
import com.amadeus.kurisu.ui.theme.DeepBlack
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var biometricAuthManager: BiometricAuthManager

    @Inject
    lateinit var assetRepository: AssetRepository

    @Inject
    lateinit var kurisuFrameCache: KurisuFrameCache

    @Inject
    lateinit var spamProvider: dagger.Lazy<SpamBlacklistRepository>

    @Inject lateinit var dbProvider: dagger.Lazy<com.amadeus.kurisu.data.database.AmadeusDatabase>
    @Inject lateinit var backupProvider: dagger.Lazy<com.amadeus.kurisu.core.export.PortableBackup>
    private var ready = false
    private var entryHandled = false

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("entry_handled", entryHandled)
        super.onSaveInstanceState(outState)
    }

    private val mainViewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        entryHandled = savedInstanceState?.getBoolean("entry_handled") == true

        lifecycleScope.launch {
            val opened = kotlinx.coroutines.withContext(Dispatchers.IO) {
                runCatching { dbProvider.get().openHelper.writableDatabase.isOpen }.getOrDefault(false)
            }
            if (!opened) {
                android.app.AlertDialog.Builder(this@MainActivity)
                    .setTitle("Archivio non disponibile")
                    .setMessage("Impossibile aprire i dati. Nessun ripristino automatico. Sblocca il telefono e riprova. Non disinstallare Amadeus e non cancellarne i dati.")
                    .setCancelable(false)
                    .setPositiveButton("Riprova") { _, _ -> recreate() }
                    .setNegativeButton("Esci") { _, _ -> finish() }
                    .show()
                return@launch
            }
            ready = true
            startAmadeus()
            if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
                mainViewModel.onHostResumed()
            }
        }
    }

    private fun startAmadeus() {
        // ── Import and verify external assets on background thread ────────────
        lifecycleScope.launch(Dispatchers.IO) {
            AssetImporter.importAll(applicationContext)
            assetRepository.verifyAndSignalLoaded()
        }

        handleIncomingIntent(intent)

        setContent {
            AmadeusTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = DeepBlack
                ) {
                    AmadeusNavHost(
                        mainViewModel = mainViewModel,
                        frameCache = kurisuFrameCache,
                        spamRepository = spamProvider.get(),
                        backup = backupProvider.get(),
                        onExitApp = { finish() }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        entryHandled = false
        setIntent(intent)
        if (ready) handleIncomingIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        if (ready) mainViewModel.onHostResumed()
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (entryHandled) return
        entryHandled = true
        if (intent?.action == Intent.ACTION_SEND) {
            @Suppress("DEPRECATION")
            val file = runCatching {
                if (android.os.Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, android.net.Uri::class.java)
                } else {
                    intent.getParcelableExtra<android.os.Parcelable>(Intent.EXTRA_STREAM) as? android.net.Uri
                }
            }.getOrNull()
            if (file?.scheme == "content" && intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0 &&
                file.authority != android.provider.ContactsContract.AUTHORITY) {
                mainViewModel.selectDocument(file)
                mainViewModel.triggerQuickTalkEntry()
            }
            intent.replaceExtras(null as Bundle?)
        } else if (intent?.action == AmadeusQuickTileService.ACTION_QUICK_TALK) {
            mainViewModel.triggerQuickTalkEntry()
        }
    }
}

@Composable
fun AmadeusNavHost(
    mainViewModel: MainViewModel,
    frameCache: KurisuFrameCache,
    spamRepository: SpamBlacklistRepository,
    backup: com.amadeus.kurisu.core.export.PortableBackup,
    onExitApp: () -> Unit = {},
) {
    val navController = rememberNavController()
    val audioSettings by mainViewModel.audioSettings.collectAsStateWithLifecycle()
    val quickTalkTrigger by mainViewModel.quickTalkTrigger.collectAsStateWithLifecycle()

    LaunchedEffect(quickTalkTrigger) {
        if (quickTalkTrigger > 0L && !mainViewModel.shouldShowOnboarding()) {
            navController.navigate("main") {
                launchSingleTop = true
            }
        }
    }

    NavHost(
        navController = navController,
        startDestination = "splash",
        enterTransition = { fadeIn(animationSpec = tween(280)) },
        exitTransition = { fadeOut(animationSpec = tween(220)) },
        popEnterTransition = { fadeIn(animationSpec = tween(260)) },
        popExitTransition = { fadeOut(animationSpec = tween(220)) }
    ) {
        composable("splash") {
            SplashScreen(
                viewModel = mainViewModel,
                onComplete = {
                    val target = if (mainViewModel.shouldShowOnboarding()) "onboarding" else "main"
                    navController.navigate(target) {
                        launchSingleTop = true
                    }
                },
                onExitApp = onExitApp
            )
        }

        composable("onboarding") {
            OnboardingSetupScreen(
                viewModel = mainViewModel,
                onFinishOnboarding = {
                    navController.navigate("main") {
                        popUpTo("splash") { inclusive = false }
                        launchSingleTop = true
                    }
                }
            )
        }

        composable("main") {
            MainScreen(
                backup = backup,
                viewModel = mainViewModel,
                frameCache = frameCache,
                onNavigateToPermissions = {
                    navController.navigate("permissions")
                },
                onNavigateToCall = {
                    navController.navigate("call")
                },
                onNavigateToMyNotes = { tabIndex, calendarView ->
                    navController.navigate("mynotes?tab=$tabIndex&calendar=$calendarView")
                },
                onDisconnectSession = {
                    mainViewModel.disconnectLiveSession()
                    navController.popBackStack("splash", inclusive = false)
                }
            )
        }

        composable(
            route = "mynotes?tab={tab}&calendar={calendar}",
            arguments = listOf(
                navArgument("tab") {
                    type = NavType.IntType
                    defaultValue = 0
                },
                navArgument("calendar") {
                    type = NavType.BoolType
                    defaultValue = false
                }
            )
        ) { backStackEntry ->
            val initialTab = backStackEntry.arguments?.getInt("tab") ?: 0
            val initialCal = backStackEntry.arguments?.getBoolean("calendar") ?: false
            MyNotesScreen(
                viewModel = mainViewModel,
                initialTab = initialTab,
                initialCalendarView = initialCal,
                onNavigateBack = { navController.popBackStack() }
            )
        }

        composable("call") {
            KurisuCallScreen(
                viewModel = mainViewModel,
                frameCache = frameCache,
                onEndCall = {
                    navController.popBackStack()
                }
            )
        }

        composable("permissions") {
            PermissionsAndBlacklistScreen(
                spamRepository = spamRepository,
                mainViewModel = mainViewModel,
                reactionDelayMs = audioSettings.reactionDelayMs,
                onReactionDelayChange = { delayMs ->
                    mainViewModel.setReactionDelayMs(delayMs)
                },
                onPermissionsUpdated = {
                    mainViewModel.onHostResumed()
                },
                onNavigateBack = {
                    navController.popBackStack()
                }
            )
        }
    }
}
