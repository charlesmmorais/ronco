package io.github.charlesmmorais.ronco.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import io.github.charlesmmorais.ronco.RoncoApp
import io.github.charlesmmorais.ronco.ui.screens.*
import io.github.charlesmmorais.ronco.ui.theme.RoncoTheme

private data class Tab(val route: String, val label: String, val icon: ImageVector)

private val tabs = listOf(
    Tab("painel", "Painel", Icons.Filled.Speed),
    Tab("diagnostico", "Diagnóstico", Icons.Filled.CarRepair),
    Tab("mecanico", "Mecânico", Icons.Filled.AutoAwesome),
    Tab("viagens", "Viagens", Icons.Filled.Route),
    Tab("ajustes", "Ajustes", Icons.Filled.Settings),
)

class MainActivity : ComponentActivity() {
    private val app get() = application as RoncoApp

    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (Build.VERSION.SDK_INT >= 31 && result[Manifest.permission.BLUETOOTH_CONNECT] == false) {
            Toast.makeText(this, "Sem a permissão de Bluetooth não dá para falar com o adaptador.", Toast.LENGTH_LONG).show()
        } else app.session.connect()
    }

    /** Pede as permissões necessárias e conecta (ao adaptador ou ao simulador). */
    fun connect() {
        if (app.settings.current.simulator) { app.session.connect(); return }
        val needed = buildList {
            if (Build.VERSION.SDK_INT >= 31) add(Manifest.permission.BLUETOOTH_CONNECT)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (needed.isEmpty()) app.session.connect() else permissions.launch(needed.toTypedArray())
    }

    fun requestBluetoothPermission(then: () -> Unit) {
        if (Build.VERSION.SDK_INT < 31 || ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED) then()
        else permissions.launch(arrayOf(Manifest.permission.BLUETOOTH_CONNECT))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            RoncoTheme {
                val nav = rememberNavController()
                val entry by nav.currentBackStackEntryAsState()
                val route = entry?.destination?.route
                Scaffold(
                    bottomBar = {
                        if (tabs.any { it.route == route }) NavigationBar {
                            tabs.forEach { t ->
                                NavigationBarItem(
                                    selected = route == t.route,
                                    onClick = {
                                        nav.navigate(t.route) {
                                            popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                            launchSingleTop = true; restoreState = true
                                        }
                                    },
                                    icon = { Icon(t.icon, null) },
                                    label = { Text(t.label, maxLines = 1, softWrap = false, fontSize = 11.sp) }
                                )
                            }
                        }
                    }
                ) { pad ->
                    NavHost(nav, "painel", Modifier.padding(pad)) {
                        composable("painel") { DashboardScreen(app, ::connect, onOpenDiagnostics = { nav.navigate("diagnostico") }) }
                        composable("diagnostico") { DiagnosticsScreen(app, ::connect, onAsk = { q -> app.mechanicQuestion = q; nav.navigate("mecanico") }) }
                        composable("mecanico") { MechanicScreen(app) }
                        composable("viagens") { TripsScreen(app) }
                        composable("ajustes") { SettingsScreen(app, ::requestBluetoothPermission, onLab = { nav.navigate("laboratorio") }, onLog = { nav.navigate("log") }) }
                        composable("laboratorio") { LabScreen(app, onBack = { nav.popBackStack() }) }
                        composable("log") { LogScreen(app, onBack = { nav.popBackStack() }) }
                    }
                }
            }
        }
    }
}
