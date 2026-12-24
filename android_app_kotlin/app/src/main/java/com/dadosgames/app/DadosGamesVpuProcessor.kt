package com.dadosgames.app

import android.content.Context
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * Pool nativo de processamento paralelo (VPUs virtuais) do Dados Games no celular.
 * Separa threads de I/O e streaming HTTP Range, persistencia SQLite WAL e
 * tarefas de verificacao/Aether para evitar travamentos durante o jogo.
 */
object DadosGamesVpuProcessor {

    val vpuStream = Executors.newFixedThreadPool(2)
    val vpuSave = Executors.newSingleThreadExecutor()
    val vpuCompute = Executors.newFixedThreadPool(2)

    private val dispatchedJobs = AtomicLong(0L)
    private val lastEngineUsed = java.util.concurrent.atomic.AtomicReference("IDLE")

    fun recordDispatch(engineName: String) {
        dispatchedJobs.incrementAndGet()
        lastEngineUsed.set(engineName)
    }

    fun statusJson(context: Context): String {
        val rt = Runtime.getRuntime()
        val maxMb = rt.maxMemory() / (1024L * 1024L)
        val usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L)
        return JSONObject()
            .put("ok", true)
            .put("vpuPool", JSONObject()
                .put("streamWorkers", 2)
                .put("saveWorkers", 1)
                .put("computeWorkers", 2)
                .put("dispatchedJobs", dispatchedJobs.get())
                .put("lastEngine", lastEngineUsed.get())
            )
            .put("cpuCores", rt.availableProcessors())
            .put("heapUsedMb", usedMb)
            .put("heapMaxMb", maxMb)
            .put("aetherForceProfile", "v5_mobile_bridge")
            .put("nativeX86ShadPs4Supported", false)
            .put("installedEmulators", PhoneGameRuntimeEngine.listInstalledEmulators(context))
            .toString()
    }
}
