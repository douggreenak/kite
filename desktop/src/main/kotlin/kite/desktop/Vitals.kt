package kite.desktop

import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.serialization.Serializable
import oshi.SystemInfo
import oshi.hardware.CentralProcessor

/** How hard one computer is working. Loads go from 0 to 1, sizes are in GB and network speeds in MB a second. Null means the computer does not say. */
@Serializable data class Vitals(
    val cpu: Double = 0.0, val cores: List<Double> = emptyList(), val memory: Double = 0.0, val memoryAll: Double = 0.0, val disk: Double = 0.0, val diskAll: Double = 0.0,
    val down: Double = 0.0, val up: Double = 0.0, val gpu: Double? = null, val gpuMemory: Double? = null, val heat: Double? = null, val upHours: Double = 0.0)

/** What does not change while a computer is on. */
@Serializable data class Machine(val name: String, val os: String, val cpu: String, val cores: Int, val memory: Double, val gpu: String, val gpuMemory: Double, val version: String) {
    /** A rough order of how fast a graphics card trains splats. */
    val graphics: Double get() { val g = gpu.lowercase(); return when { "rtx" in g -> 100.0; "geforce" in g || "nvidia" in g || "quadro" in g -> 70.0; "radeon rx" in g || "radeon pro" in g -> 60.0; "apple" in g -> 45.0; "arc" in g -> 40.0; "radeon" in g || "amd" in g -> 15.0; g.isBlank() -> 0.0; else -> 8.0 } + gpuMemory.coerceAtMost(48.0) }
}

/** Reads this computer's own gauges. One is kept for the whole app, because speeds are measured between two readings. */
object Meter {
    val version: String = System.getProperty("jpackage.app-version") ?: "dev"
    private val info by lazy { SystemInfo() }
    private val smi: String? by lazy { listOf("nvidia-smi", "C:\\Windows\\System32\\nvidia-smi.exe").firstOrNull { run(it, "-L") != null } }
    private var ticks: LongArray? = null; private var each: Array<LongArray>? = null; private var net = 0L to 0L; private var at = 0L; private var card: List<Double>? = null; private var cardAt = 0L

    private fun run(vararg c: String): String? = try { val p = ProcessBuilder(*c).redirectErrorStream(true).start(); p.outputStream.close(); if (!p.waitFor(4, TimeUnit.SECONDS)) { p.destroyForcibly(); null } else p.inputStream.bufferedReader().readText().takeIf { p.exitValue() == 0 } } catch (e: Exception) { null }

    val machine: Machine by lazy {
        val h = info.hardware; val cards = try { h.graphicsCards.map { it.name.trim() to it.vRam / 1e9 } } catch (e: Throwable) { emptyList() }
        val n = smi?.let { run(it, "--query-gpu=name,memory.total", "--format=csv,noheader,nounits") }?.lines()?.firstOrNull()?.split(',')
        val best = n?.let { "NVIDIA " + it[0].trim().removePrefix("NVIDIA ") to (it.getOrNull(1)?.trim()?.toDoubleOrNull() ?: 0.0) / 1024 } ?: cards.maxByOrNull { Machine("", "", "", 0, 0.0, it.first, it.second, "").graphics } ?: ("" to 0.0)
        val o = info.operatingSystem
        Machine(host(), "${o.family.replace("GNU/Linux", "Linux")} ${o.versionInfo.version ?: ""}".trim(), h.processor.processorIdentifier.name.replace(Regex("\\((R|TM)\\)|CPU|@.*"), " ").replace(Regex("\\s+"), " ").trim(), h.processor.logicalProcessorCount, h.memory.total / GB, best.first, best.second, version)
    }
    private fun host() = try { java.net.InetAddress.getLocalHost().hostName.substringBefore('.') } catch (e: Exception) { System.getenv("COMPUTERNAME") ?: System.getenv("HOSTNAME") ?: "This computer" }

    @Synchronized fun read(folder: File): Vitals {
        val h = info.hardware; val p: CentralProcessor = h.processor; val now = System.nanoTime()
        val t = ticks; val e = each; ticks = p.systemCpuLoadTicks; each = p.processorCpuLoadTicks
        val cpu = if (t == null) 0.0 else p.getSystemCpuLoadBetweenTicks(t); val cores = if (e == null) emptyList() else p.getProcessorCpuLoadBetweenTicks(e).toList()
        // Addresses starting with 127 are this computer talking to itself.
        val ifs = try { h.getNetworkIFs(false) } catch (x: Throwable) { emptyList() }; val got = ifs.sumOf { it.bytesRecv } to ifs.sumOf { it.bytesSent }; val sec = (now - at) / 1e9
        val speed = if (at == 0L || sec <= 0) 0.0 to 0.0 else (got.first - net.first).coerceAtLeast(0) / sec / 1e6 to (got.second - net.second).coerceAtLeast(0) / sec / 1e6; net = got; at = now
        smi?.let { if (now - cardAt > 4e9) { cardAt = now; card = run(it, "--query-gpu=utilization.gpu,memory.used,temperature.gpu", "--format=csv,noheader,nounits")?.lines()?.firstOrNull()?.split(',')?.map { v -> v.trim().toDoubleOrNull() ?: -1.0 } } }
        val heat = try { h.sensors.cpuTemperature.takeIf { it > 5 && it < 130 } } catch (x: Throwable) { null }; val d = generateSequence(folder) { it.parentFile }.firstOrNull { it.exists() }
        return Vitals(cpu.coerceIn(0.0, 1.0), cores.map { it.coerceIn(0.0, 1.0) }, (h.memory.total - h.memory.available) / GB, h.memory.total / GB, (d?.let { it.totalSpace - it.usableSpace } ?: 0) / GB, (d?.totalSpace ?: 0) / GB, speed.first, speed.second,
            card?.getOrNull(0)?.takeIf { it >= 0 }?.div(100), card?.getOrNull(1)?.takeIf { it >= 0 }?.div(1024), heat, info.operatingSystem.systemUptime / 3600.0)
    }
    private const val GB = 1073741824.0
}

/** Stops the computer from going to sleep while there is work. */
object Awake {
    private var tool: Process? = null; private var thread: Thread? = null
    @Synchronized fun keep(on: Boolean) {
        if (on == (tool?.isAlive == true || thread?.isAlive == true)) return
        if (!on) { tool?.destroy(); tool = null; thread?.interrupt(); thread = null; return }
        val me = ProcessHandle.current().pid(); val os = System.getProperty("os.name").lowercase()
        try {
            if ("mac" in os) tool = ProcessBuilder("caffeinate", "-i", "-w", "$me").start()
            // Windows forgets the request when the thread that made it ends.
            else if ("windows" in os) thread = Thread({ com.sun.jna.platform.win32.Kernel32.INSTANCE.SetThreadExecutionState(0x80000001.toInt()); try { Thread.sleep(Long.MAX_VALUE) } catch (e: InterruptedException) { com.sun.jna.platform.win32.Kernel32.INSTANCE.SetThreadExecutionState(0x80000000.toInt()) } }, "awake").apply { isDaemon = true; start() }
            else tool = ProcessBuilder("systemd-inhibit", "--what=idle:sleep", "--who=Splatter", "--why=Making a map or model", "tail", "--pid=$me", "-f", "/dev/null").redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
        } catch (e: Throwable) { }
    }
}
