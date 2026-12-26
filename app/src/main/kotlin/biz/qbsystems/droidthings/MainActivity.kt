package biz.qbsystems.droidthings

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import biz.qbsystems.droidthings.ui.MainScreen

class MainActivity : ComponentActivity() {
    private val viewModel by viewModels<MainViewModel> {
        viewModelFactory { initializer { MainViewModel((application as DroidThingsApp).services) } }
    }

    // The result does not matter: images are made with or without the progress notification.
    private val askForNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Not again when the screen turns, or when the app is opened from the list of recent ones.
        if (savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) takeShared(intent)
        setContent {
            MainScreen(
                viewModel,
                onImport = {
                    askForNotifications()
                    viewModel.imports.add(it)
                },
                onGenerate = {
                    askForNotifications()
                    viewModel.generate()
                },
            )
        }
    }

    private fun askForNotifications() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) askForNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        takeShared(intent)
    }

    /** Another app shared text with this one. */
    private fun takeShared(intent: Intent) {
        if (intent.action == Intent.ACTION_SEND) intent.getStringExtra(Intent.EXTRA_TEXT)?.let(viewModel::takeShared)
    }

    override fun onStart() {
        super.onStart()
        // A busy Mac may answer late, which would look like a lost connection.
        if (viewModel.generator.running.value == null) {
            viewModel.server.refresh()
            viewModel.generator.carryOn()
        }
    }
}
