package io.github.charlesmmorais.ronco.bt

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import io.github.charlesmmorais.ronco.obd.ObdTimeoutException
import io.github.charlesmmorais.ronco.obd.ObdTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID

/** ELM327 por Bluetooth clássico (perfil serial SPP/RFCOMM). */
@SuppressLint("MissingPermission")
class BluetoothSppTransport private constructor(private val socket: BluetoothSocket) : ObdTransport {
    private val input = socket.inputStream
    private val output = socket.outputStream

    override suspend fun send(command: String, timeoutMs: Long): String = withContext(Dispatchers.IO) {
        while (input.available() > 0) input.read() // descarta lixo de respostas anteriores
        output.write("$command\r".toByteArray(Charsets.US_ASCII))
        output.flush()
        val sb = StringBuilder()
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            if (input.available() > 0) {
                val b = input.read()
                if (b < 0) throw IOException("Conexão encerrada pelo adaptador")
                if (b == '>'.code) break
                if (b != 0) sb.append(b.toChar())
            } else {
                if (System.currentTimeMillis() > deadline) throw ObdTimeoutException(command)
                delay(4)
            }
        }
        sb.toString()
    }

    override fun close() { runCatching { socket.close() } }

    companion object {
        val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

        fun bondedDevices(adapter: BluetoothAdapter?): List<BluetoothDevice> =
            adapter?.bondedDevices?.sortedByDescending { d ->
                val n = (d.name ?: "").uppercase()
                if ("OBD" in n || "ELM" in n || "V-LINK" in n || "VGATE" in n) 1 else 0
            } ?: emptyList()

        /**
         * Tenta três jeitos de abrir o socket — os clones chineses nem sempre aceitam o primeiro.
         */
        suspend fun connect(adapter: BluetoothAdapter, address: String): BluetoothSppTransport = withContext(Dispatchers.IO) {
            val device = adapter.getRemoteDevice(address)
            adapter.cancelDiscovery()
            val attempts: List<() -> BluetoothSocket> = listOf(
                { device.createRfcommSocketToServiceRecord(SPP_UUID) },
                { device.createInsecureRfcommSocketToServiceRecord(SPP_UUID) },
                { device.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType).invoke(device, 1) as BluetoothSocket },
            )
            var last: Exception? = null
            for (make in attempts) {
                try {
                    val s = make()
                    s.connect()
                    return@withContext BluetoothSppTransport(s)
                } catch (e: Exception) {
                    last = e
                }
            }
            throw IOException("Não foi possível conectar ao adaptador: ${last?.message}", last)
        }
    }
}
