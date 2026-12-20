package io.github.charlesmmorais.ronco.obd

/**
 * Canal bruto com um adaptador ELM327 (Bluetooth clássico, BLE, Wi-Fi ou simulador).
 * [send] envia um comando (sem o '\r') e devolve o texto recebido até o prompt '>' (exclusive).
 */
interface ObdTransport {
    suspend fun send(command: String, timeoutMs: Long = 2_000): String
    fun close()
}

class ObdTimeoutException(command: String) : Exception("Sem resposta do adaptador para '$command'")
