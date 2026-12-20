package io.github.charlesmmorais.ronco.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.charlesmmorais.ronco.RoncoApp
import io.github.charlesmmorais.ronco.data.TripEntity
import io.github.charlesmmorais.ronco.obd.FuelAdvisor
import io.github.charlesmmorais.ronco.obd.FuelMix
import io.github.charlesmmorais.ronco.ui.*
import io.github.charlesmmorais.ronco.ui.theme.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun TripsScreen(app: RoncoApp) {
    val trips by app.db.trips().all().collectAsStateWithLifecycle(emptyList())
    val current by app.session.trip.collectAsStateWithLifecycle()
    val prefs by app.settings.prefs.collectAsStateWithLifecycle()
    val live by app.session.live.collectAsStateWithLifecycle()
    var fillDialog by remember { mutableStateOf(false) }

    val real = trips.filter { !it.simulated && it.kmPerLiter != null && it.distanceKm > 2 }
    fun avg(list: List<TripEntity>) = if (list.sumOf { it.fuelLiters } > 0.5) list.sumOf { it.distanceKm } / list.sumOf { it.fuelLiters } else null
    val kmlGas = avg(real.filter { it.ethanolShare < 0.2 })
    val kmlEth = avg(real.filter { it.ethanolShare > 0.8 })

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
        item {
            Text("Viagens e consumo", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            current?.let { t ->
                SectionTitle("Viagem em andamento")
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatTile("Distância", "%.1f".format(t.distanceKm), "km", Modifier.weight(1f))
                    StatTile("Média", t.kmPerLiter?.let { "%.1f".format(it) } ?: "—", "km/L", Modifier.weight(1f))
                    StatTile("Gasto", "%.2f".format(t.fuelLiters), "L", Modifier.weight(1f))
                }
            }
            SectionTitle("No tanque: ${FuelMix(prefs.ethanolShare).label}")
            OutlinedButton(onClick = { fillDialog = true }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Filled.LocalGasStation, null); Spacer(Modifier.width(6.dp)); Text("Registrar abastecimento")
            }
            AdvisorCard(app, prefs.gasPrice, prefs.ethanolPrice, kmlGas, kmlEth)
            SectionTitle(if (trips.isEmpty()) "Nenhuma viagem ainda" else "Histórico")
            if (trips.isEmpty()) Text("As viagens são gravadas sozinhas enquanto o app está conectado e o motor ligado.",
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        items(trips, key = { it.id }) { TripRow(it) }
    }

    if (fillDialog) FillDialog(
        tankPercent = live["fuel_level"]?.value,
        tankLiters = app.session.profile.tankLiters ?: 45.0,
        onDismiss = { fillDialog = false },
        onSave = { ethanol, liters, remainingL ->
            app.settings.update { p ->
                p.copy(ethanolShare = FuelMix.afterFill(FuelMix(p.ethanolShare), remainingL, if (ethanol) FuelMix.ETHANOL else FuelMix.GASOLINE, liters).ethanolShare)
            }
            fillDialog = false
        }
    )
}

@Composable
private fun AdvisorCard(app: RoncoApp, gas: Double, eth: Double, kmlGas: Double?, kmlEth: Double?) {
    var g by remember { mutableStateOf("%.2f".format(gas)) }
    var e by remember { mutableStateOf("%.2f".format(eth)) }
    val gp = g.replace(',', '.').toDoubleOrNull(); val ep = e.replace(',', '.').toDoubleOrNull()
    SectionTitle("Etanol ou gasolina?")
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(14.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(g, { g = it; it.replace(',', '.').toDoubleOrNull()?.let { v -> app.settings.update { p -> p.copy(gasPrice = v) } } },
                    Modifier.weight(1f), label = { Text("Gasolina R$/L") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
                OutlinedTextField(e, { e = it; it.replace(',', '.').toDoubleOrNull()?.let { v -> app.settings.update { p -> p.copy(ethanolPrice = v) } } },
                    Modifier.weight(1f), label = { Text("Etanol R$/L") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
            }
            if (gp != null && ep != null && gp > 0) {
                val v = FuelAdvisor.compare(gp, ep, kmlGas, kmlEth)
                Text("Abasteça com ${v.best.lowercase()}", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold, color = Laranja)
                Text("Custo por km: gasolina R$ %.3f · etanol R$ %.3f. Relação de preço %.0f%%.".format(v.costPerKmGasoline, v.costPerKmEthanol, v.ratio * 100),
                    style = MaterialTheme.typography.bodySmall)
                Text(if (v.usedMeasured) "Calculado com o consumo medido no seu carro (%.1f km/L gasolina, %.1f km/L etanol).".format(kmlGas, kmlEth)
                    else "Usando a regra dos 70%. Rode alguns tanques de cada combustível e o app passa a usar o consumo real do seu carro.",
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

@Composable
private fun TripRow(t: TripEntity) {
    val fmt = remember { SimpleDateFormat("dd/MM HH:mm", Locale("pt", "BR")) }
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(fmt.format(Date(t.startedAt)) + if (t.simulated) " · simulador" else "", fontWeight = FontWeight.Medium)
            Text("%.1f km · %.0f min · média %.0f km/h · %s".format(
                t.distanceKm, (t.endedAt - t.startedAt) / 60000.0, t.avgSpeed, FuelMix(t.ethanolShare).label.lowercase()),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(t.kmPerLiter?.let { "%.1f km/L".format(it) } ?: "—", fontWeight = FontWeight.SemiBold)
    }
    HorizontalDivider()
}

@Composable
private fun FillDialog(tankPercent: Double?, tankLiters: Double, onDismiss: () -> Unit, onSave: (Boolean, Double, Double) -> Unit) {
    var ethanol by remember { mutableStateOf(false) }
    var liters by remember { mutableStateOf("") }
    var pct by remember { mutableStateOf(tankPercent?.let { "%.0f".format(it) } ?: "") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Abastecimento") },
        text = {
            Column {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!ethanol, { ethanol = false }, { Text("Gasolina") })
                    FilterChip(ethanol, { ethanol = true }, { Text("Etanol") })
                }
                OutlinedTextField(liters, { liters = it }, label = { Text("Litros colocados") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                OutlinedTextField(pct, { pct = it }, label = { Text("Tanque antes de abastecer (%)") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    supportingText = { Text(if (tankPercent != null) "Lido do carro" else "Estimativa pelo marcador") })
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val l = liters.replace(',', '.').toDoubleOrNull() ?: return@TextButton
                val p = (pct.replace(',', '.').toDoubleOrNull() ?: 10.0).coerceIn(0.0, 100.0)
                onSave(ethanol, l, tankLiters * p / 100)
            }) { Text("Salvar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}
