package kite.desktop

import com.sun.net.httpserver.*
import androidx.compose.runtime.*
import java.io.*
import java.net.*
import java.net.http.*
import java.nio.ByteBuffer
import java.nio.file.*
import java.security.*
import java.time.Duration
import java.util.UUID
import java.util.concurrent.*
import javax.crypto.*
import javax.crypto.spec.*
import kotlin.concurrent.thread
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*

/*
 * Several computers working on one project. The main one keeps the project and hands out pieces, and the others ask it for work.
 * Helpers only ever call out, so nothing has to be opened in their firewalls.
 *
 * Everything sent is sealed with a key made from the fleet code, so nobody without the code can read a photo, join or send a result.
 * A piece is one of a few fixed kinds of work with its numbers. It never carries a command to run.
 */

const val FLEET_PORT = 47655; private const val PROTOCOL = 1; private const val CHUNK = 4 shl 20
private val wire = Json { ignoreUnknownKeys = true; encodeDefaults = true }

class Code private constructor() { companion object {
    private const val LETTERS = "ABCDEFGHJKMNPQRSTUVWXYZ23456789" // none that look alike
    fun make(): String { val r = SecureRandom(); return show(String(CharArray(12) { LETTERS[r.nextInt(LETTERS.length)] })) }
    fun plain(s: String) = s.uppercase().filter { it in LETTERS }
    fun show(s: String) = plain(s).chunked(4).joinToString("-")
    fun whole(s: String) = plain(s).length == 12
} }

/** Locks and unlocks messages. Each gets its own number, and says which session and direction it belongs to, so none can be used again elsewhere. */
class Seal(code: String, hub: String) {
    private val key = SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(Code.plain(code).toCharArray(), "splatter-fleet:$hub".toByteArray(), 200_000, 256)).encoded, "AES")
    private val random = SecureRandom()
    fun lock(head: JsonObject, body: ByteArray, about: String): ByteArray {
        val n = ByteArray(12).also(random::nextBytes); val h = head.toString().toByteArray(); val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, n)); c.updateAAD(about.toByteArray())
        val o = ByteArrayOutputStream(h.size + body.size + 48); o.write(n); c.update(ByteBuffer.allocate(4).putInt(h.size).array())?.let(o::write); c.update(h)?.let(o::write); if (body.isNotEmpty()) c.update(body)?.let(o::write); o.write(c.doFinal()); return o.toByteArray()
    }
    /** Null when it was not locked with this code for this purpose. */
    fun unlock(b: ByteArray, about: String): Pair<JsonObject, ByteArray>? = try {
        val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, b, 0, 12)); c.updateAAD(about.toByteArray()); val p = c.doFinal(b, 12, b.size - 12)
        val n = ByteBuffer.wrap(p).int; Json.parseToJsonElement(String(p, 4, n)).jsonObject to p.copyOfRange(4 + n, p.size)
    } catch (e: Exception) { null }
}

private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
private fun sum(f: File): String { val d = MessageDigest.getInstance("SHA-256"); f.inputStream().use { i -> val b = ByteArray(1 shl 16); while (true) { val n = i.read(b); if (n < 0) break; d.update(b, 0, n) } }; return hex(d.digest()) }
private fun place(from: File, to: File) { to.parentFile.mkdirs(); try { Files.createLink(to.toPath(), from.toPath()) } catch (e: Exception) { from.copyTo(to, true) } }
private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull ?: ""
/** Names inside a piece are short and plain, so one can never point outside its folder. */
private fun safe(n: String) = n.isNotEmpty() && n.length < 200 && !n.startsWith("/") && n.split('/').all { it.isNotEmpty() && it != "." && it != ".." && it.all { c -> c.isLetterOrDigit() || c in "._-" } }

/** One piece, as the engine lists it. [files] and [out] go from its name inside the piece to its place in the work folder. */
@Serializable class Piece(val id: String, val kind: String, val title: String, val weight: Double = 1.0, val files: Map<String, String> = emptyMap(), val out: Map<String, String>, val spec: JsonObject = JsonObject(emptyMap()))

@Serializable data class Doing(val title: String = "", val project: String = "", val part: Double = 0.0, val step: String = "")
/** One computer, as every screen in the fleet shows it. */
@Serializable data class Member(val id: String, val machine: Machine, val vitals: Vitals = Vitals(), val doing: Doing? = null, val done: Int = 0, val busy: Double = 0.0, val paused: Boolean = false, val here: Boolean = false, val online: Boolean = true, val trouble: String? = null, val speed: Double = 0.0)
@Serializable data class Overview(val hub: String = "", val members: List<Member> = emptyList(), val waiting: Int = 0, val running: Int = 0, val finished: Int = 0, val project: String = "")

/** The main computer. */
class Hub(val code: String, val root: File, port: Int = FLEET_PORT, val id: String = UUID.randomUUID().toString().take(12), private val changed: () -> Unit = {}) : Closeable {
    companion object { const val HERE = "here"; const val GONE = 20_000L }
    private class Task(val piece: Piece, val work: File, val project: String, val only: String?) {
        val key = UUID.randomUUID().toString(); val on = HashMap<String, Long>(); val refused = HashSet<String>(); var done = false; var parts = HashMap<String, Double>(); var why: String? = null; var tries = 0
    }
    private class Seen(var m: Member, var at: Long, var fails: Int = 0, var last: String = "")
    private val seal = Seal(code, id); val session = UUID.randomUUID().toString(); private val used = ConcurrentHashMap<String, Long>()
    private val lock = Any(); private val tasks = LinkedHashMap<String, Task>(); private val members = LinkedHashMap<String, Seen>(); private val shared = HashMap<String, File>(); private val sums = ConcurrentHashMap<String, String>(); private var finished = 0; private val times = HashMap<String, MutableList<Double>>()
    @Volatile private var open = true; private val inbox = File(root, ".fleet/inbox").apply { deleteRecursively(); mkdirs() }
    private val server: HttpServer = try { HttpServer.create(InetSocketAddress(port), 0) } catch (e: BindException) { HttpServer.create(InetSocketAddress(0), 0) }
    private val pool = Executors.newFixedThreadPool(24) { Thread(it, "fleet").apply { isDaemon = true } }
    val port: Int get() = server.address.port
    private var finder: DatagramSocket? = null

    init {
        members[HERE] = Seen(Member(HERE, Meter.machine, here = true), Long.MAX_VALUE)
        server.createContext("/splatter") { x -> x.use { val b = buildJsonObject { put("splatter", PROTOCOL); put("hub", id); put("session", session); put("name", Meter.machine.name) }.toString().toByteArray(); x.sendResponseHeaders(200, b.size.toLong()); x.responseBody.write(b) } }
        server.createContext("/fleet") { x -> x.use { answer(x) } }; server.executor = pool; server.start()
        thread(isDaemon = true, name = "fleet-watch") { while (open) { try { val v = Meter.read(root); synchronized(lock) { members[HERE]!!.let { it.m = it.m.copy(vitals = v) }; forget() } } catch (e: Exception) { }; changed(); Thread.sleep(2000) } }
        // Answers helpers that ask the network where the main computer is.
        thread(isDaemon = true, name = "fleet-find") { try { DatagramSocket(null).use { s -> s.reuseAddress = true; s.bind(InetSocketAddress(FLEET_PORT)); finder = s; val b = ByteArray(200)
            while (open) { val p = DatagramPacket(b, b.size); s.receive(p); if (String(b, 0, p.length) == "splatter-fleet?") { val a = "splatter-fleet:${this.port}:${Meter.machine.name}".toByteArray(); s.send(DatagramPacket(a, a.size, p.socketAddress)) } } } } catch (e: IOException) { } }
    }

    /** Addresses of this computer, for typing in by hand. */
    val addresses: List<String> get() = NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback && !it.isVirtual && listOf("docker", "br-", "veth", "virbr").none { v -> it.name.startsWith(v) } }.flatMap { it.inetAddresses.toList() }.filterIsInstance<Inet4Address>().filter { !it.isLinkLocalAddress }.map { it.hostAddress + if (port == FLEET_PORT) "" else ":$port" }

    fun view(): Overview = synchronized(lock) { Overview(Meter.machine.name, members.values.map { it.m }, tasks.values.count { !it.done && it.on.isEmpty() }, tasks.values.count { !it.done && it.on.isNotEmpty() }, finished, tasks.values.firstOrNull { !it.done }?.project ?: "") }
    val helpers: Int get() = synchronized(lock) { members.values.count { !it.m.here && it.m.online && !it.m.paused } }
    fun pause(id: String, on: Boolean) { synchronized(lock) { members[id]?.let { it.m = it.m.copy(paused = on, trouble = if (on) it.m.trouble else null); it.fails = 0; if (on && id != HERE) drop(id) } }; changed() }
    fun remove(id: String) { synchronized(lock) { if (id != HERE) { drop(id); members.remove(id) } }; changed() }
    private fun drop(id: String) { tasks.values.forEach { it.on.remove(id); it.parts.remove(id) }; members[id]?.let { it.m = it.m.copy(doing = null) } }
    private fun forget() { val now = System.currentTimeMillis(); members.values.forEach { if (!it.m.here && it.m.online && now - it.at > GONE) { it.m = it.m.copy(online = false, vitals = Vitals()); drop(it.m.id) } }; used.entries.removeIf { now - it.value > 300_000 } }

    /** The computer best at splats, by its graphics card. */
    fun bestForSplats(): String = synchronized(lock) { members.values.filter { it.m.online && !it.m.paused }.maxByOrNull { it.m.machine.graphics + if (it.m.here) 5 else 0 }?.m?.id ?: HERE }
    fun name(id: String) = synchronized(lock) { if (id == HERE) "this computer" else members[id]?.m?.machine?.name ?: "another computer" }

    /**
     * Gets every piece done, by this computer and all the helpers, and puts the results in [work]. This computer does its share with [here].
     * [only] gives it to one computer. If that one disappears, this computer takes over.
     */
    fun run(work: File, pieces: List<Piece>, project: String, stopped: () -> Boolean, only: String? = null, say: (Double, String) -> Unit, here: (Piece, File, () -> Boolean, (Double, String) -> Unit) -> Unit) {
        if (pieces.any { p -> (p.files.keys + p.out.keys).any { !safe(it) } }) throw EngineError("The engine asked for an unexpected file.")
        val mine = pieces.map { Task(it, work, project, only) }; val all = pieces.sumOf { it.weight }.coerceAtLeast(1e-9); var wrong: Throwable? = null; val desk = File(work, "fleet-here")
        synchronized(lock) { mine.forEach { tasks[it.key] = it } }
        val local = thread(isDaemon = true, name = "fleet-here") {
            while (wrong == null && !stopped() && synchronized(lock) { mine.any { !it.done } }) {
                val t = take(HERE, mine) ?: run { Thread.sleep(200); null } ?: continue; val at = System.nanoTime()
                try {
                    desk.deleteRecursively(); desk.mkdirs(); t.piece.files.forEach { (n, f) -> place(File(work, f), File(desk, n)) }
                    here(t.piece, desk, { stopped() || t.done }) { p, s -> note(HERE, t, p, s) }
                    finish(HERE, t, (System.nanoTime() - at) / 1e9) { n -> File(desk, n) }
                } catch (e: Throwable) { if (!t.done && !stopped()) wrong = e; synchronized(lock) { t.on.remove(HERE); members[HERE]!!.let { it.m = it.m.copy(doing = null) } } }
            }; desk.deleteRecursively() }
        try {
            while (true) {
                if (stopped()) throw EngineError("Cancelled."); wrong?.let { throw it }
                val (done, n, who) = synchronized(lock) { Triple(mine.sumOf { if (it.done) it.piece.weight else it.piece.weight * (it.parts.values.maxOrNull() ?: 0.0) }, mine.count { it.done }, mine.filter { !it.done }.flatMap { it.on.keys }.toSet().size) }
                say(done / all, "${pieces.first().title.lowercase()}: $n of ${mine.size}" + if (who > 1) ", $who computers working" else ""); if (n == mine.size) return
                Thread.sleep(300)
            }
        } finally { if (wrong == null) wrong = CancellationException(); synchronized(lock) { mine.forEach { it.done = true; tasks.remove(it.key) }; if (tasks.isEmpty()) shared.clear() }; local.join(15_000) }
    }

    private fun take(who: String, from: Collection<Task> = tasks.values): Task? = synchronized(lock) {
        val m = members[who]?.m ?: return null; if (m.paused) return null; val now = System.currentTimeMillis()
        fun may(t: Task) = !t.done && who !in t.refused && who !in t.on && (t.only == null || t.only == who || who == HERE && members[t.only]?.m?.let { it.online && !it.paused && t.only !in t.refused } != true)
        // Once nothing is waiting, a free computer also starts on what a slow one has had for unusually long. The first answer counts.
        val t = from.firstOrNull { may(it) && it.on.isEmpty() } ?: from.filter { t -> may(t) && t.only == null && t.on.size == 1 && times[t.piece.kind]?.let { x -> x.size >= 2 && (now - t.on.values.first()) / 1000.0 > 1.6 * t.piece.weight * x.sorted()[x.size / 2] } == true }.minByOrNull { it.on.values.first() } ?: return null
        t.on[who] = now; members[who]!!.let { it.m = it.m.copy(doing = Doing(t.piece.title, t.project)) }; t
    }
    private fun note(who: String, t: Task, part: Double, step: String) = synchronized(lock) { if (who in t.on) t.parts[who] = part.coerceIn(0.0, 1.0); members[who]?.let { it.m = it.m.copy(doing = Doing(t.piece.title, t.project, part, step)) }; Unit }

    private fun finish(who: String, t: Task, seconds: Double, file: (String) -> File): Boolean = synchronized(lock) {
        members[who]?.let { it.m = it.m.copy(doing = null) }; if (t.done) return false
        val made = t.piece.out.mapKeys { file(it.key) }; if (made.keys.any { it.length() == 0L }) throw EngineError("A piece came back without its results.")
        made.forEach { (f, to) -> val x = File(t.work, to); x.parentFile.mkdirs(); Files.move(f.toPath(), x.toPath(), StandardCopyOption.REPLACE_EXISTING) }
        t.done = true; finished++; times.getOrPut(t.piece.kind) { ArrayList() }.let { it += seconds / t.piece.weight; if (it.size > 40) it.removeAt(0) }
        members[who]?.let { it.fails = 0; it.m = it.m.copy(done = it.m.done + 1, busy = it.m.busy + seconds, trouble = null) }; true
    }

    private fun answer(x: HttpExchange) {
        val b = x.requestBody.readNBytes(CHUNK + (1 shl 20)); val nonce = if (b.size > 28) hex(b.copyOf(12)) else ""; val m = if (b.size > 28) seal.unlock(b, "ask:$session") else null
        if (m == null) { Thread.sleep(300); x.sendResponseHeaders(403, -1); return }
        val r = if (used.putIfAbsent(nonce, System.currentTimeMillis()) != null || kotlin.math.abs((m.first["time"]?.jsonPrimitive?.longOrNull ?: 0) - System.currentTimeMillis()) > 120_000 && m.first.s("do") != "join") error("again")
            else try { act(m.first, m.second) } catch (e: Exception) { error(e.message ?: "The main computer had a problem.") }
        val o = seal.lock(JsonObject(r.first + ("time" to JsonPrimitive(System.currentTimeMillis()))), r.second, "answer:$nonce"); x.sendResponseHeaders(200, o.size.toLong()); x.responseBody.write(o)
    }
    private val none = ByteArray(0)
    private fun error(t: String) = buildJsonObject { put("error", t) } to none
    private fun reply(f: JsonObjectBuilder.() -> Unit = {}) = buildJsonObject(f) to none

    private fun act(q: JsonObject, body: ByteArray): Pair<JsonObject, ByteArray> {
        val who = q.s("id"); if (who.length !in 8..64 || who == HERE) return error("Unknown computer.")
        if (q.s("do") == "join") { val m = wire.decodeFromJsonElement<Machine>(q["machine"]!!)
            if ((q["protocol"]?.jsonPrimitive?.intOrNull ?: 0) != PROTOCOL || m.version != Meter.version) return error("This computer has Splatter ${m.version} and the main one has ${Meter.version}. Install the same version on both.")
            synchronized(lock) { val old = members[who]; if (old != null) drop(who); members[who] = Seen((old?.m ?: Member(who, m)).copy(machine = m, online = true, doing = null, trouble = null), System.currentTimeMillis()) }; changed(); return reply() }
        val s = synchronized(lock) { members[who]?.also { it.at = System.currentTimeMillis(); if (!it.m.online) it.m = it.m.copy(online = true) } } ?: return error("join")
        val t = synchronized(lock) { tasks[q.s("task")]?.takeIf { who in it.on && !it.done } }
        when (q.s("do")) {
            "beat" -> { val v = wire.decodeFromJsonElement<Vitals>(q["vitals"]!!); synchronized(lock) { s.m = s.m.copy(vitals = v) }; if (t != null) note(who, t, q["part"]?.jsonPrimitive?.doubleOrNull ?: 0.0, q.s("step").take(120)); val paused = s.m.paused
                return reply { put("keep", t != null); put("paused", paused); put("fleet", wire.encodeToJsonElement(view().let { o -> o.copy(members = o.members.map { it.copy(here = it.id == who) }) })) } }
            "take" -> { val n = take(who) ?: return reply(); val files = try { n.piece.files.map { (name, path) -> val f = File(n.work, path); val h = sums.getOrPut("${f.path}|${f.length()}|${f.lastModified()}") { sum(f) }; synchronized(lock) { shared[h] = f }; buildJsonObject { put("name", name); put("sum", h); put("size", f.length()) } } } catch (e: IOException) { synchronized(lock) { n.on.remove(who) }; return reply() }
                return reply { put("task", n.key); put("kind", n.piece.kind); put("title", n.piece.title); put("project", n.project); put("files", JsonArray(files)); putJsonArray("out") { n.piece.out.keys.forEach { add(it) } }; put("spec", n.piece.spec) } }
            // Only files of pieces being worked on now can be asked for, and only by what is in them.
            "get" -> { val f = synchronized(lock) { shared[q.s("sum")] } ?: return error("gone"); val at = q["at"]!!.jsonPrimitive.long; RandomAccessFile(f, "r").use { r -> val n = (r.length() - at).coerceIn(0, CHUNK.toLong()).toInt(); val b = ByteArray(n); r.seek(at); r.readFully(b); return reply() to b } }
            "put" -> { if (t == null) return error("gone"); val i = t.piece.out.keys.indexOf(q.s("name")); if (i < 0) return error("That file was not asked for."); val at = q["at"]!!.jsonPrimitive.long; if (at < 0 || at > 8L shl 30) return error("That file is too large.")
                val f = File(inbox, "${t.key}-${who.filter { it.isLetterOrDigit() }}-$i"); RandomAccessFile(f, "rw").use { r -> if (at == 0L) r.setLength(0); if (r.length() != at) return error("again"); r.seek(at); r.write(body) }; return reply() }
            "done" -> { if (t == null) return error("gone"); val names = t.piece.out.keys.toList(); finish(who, t, q["seconds"]?.jsonPrimitive?.doubleOrNull ?: 1.0) { File(inbox, "${t.key}-${who.filter { c -> c.isLetterOrDigit() }}-${names.indexOf(it)}") }; changed(); return reply() }
            "fail" -> { synchronized(lock) { if (t != null) { t.on.remove(who); t.parts.remove(who); if (q.s("why").isNotEmpty()) { t.refused += who; s.fails++; s.m = s.m.copy(trouble = q.s("why").take(300), paused = s.m.paused || s.fails >= 3) } }; s.m = s.m.copy(doing = null) }; changed(); return reply() }
            "leave" -> { synchronized(lock) { drop(who); s.m = s.m.copy(online = false, vitals = Vitals()) }; changed(); return reply() }
        }
        return error("Unknown request.")
    }
    private infix fun Pair<JsonObject, ByteArray>.to(b: ByteArray) = Pair(first, b)
    override fun close() { open = false; finder?.close(); server.stop(0); pool.shutdownNow(); inbox.deleteRecursively() }
}

/** A computer that only works for another one. */
class Helper(val code: String, address: String, val root: File, val id: String, private val machine: Machine = Meter.machine, private val changed: () -> Unit = {}, private val work: (String, JsonObject, File, () -> Boolean, (Double, String) -> Unit) -> Unit = ::doPiece) : Closeable {
    private val base = "http://" + address.trim().removePrefix("http://").trimEnd('/').let { if (':' in it) it else "$it:$FLEET_PORT" }
    private val http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(5)).build()
    @Volatile var state = "Connecting…"; private set
    @Volatile var linked = false; private set
    @Volatile var fleet = Overview(); private set
    @Volatile var vitals = Vitals(); private set
    @Volatile var doing: Doing? = null; private set
    @Volatile var done = 0; private set
    @Volatile var paused = false; private set
    @Volatile var trouble: String? = null; private set
    @Volatile private var open = true; @Volatile private var task: String? = null; @Volatile private var keep = true; @Volatile private var link: Triple<Seal, String, String>? = null; @Volatile private var ahead = 0L
    private val cache = File(root, ".fleet/files"); private val desk = File(root, ".fleet/work")

    init {
        thread(isDaemon = true, name = "helper-beat") { while (open) { try { vitals = Meter.read(root); beat() } catch (e: Exception) { lost(e) }; changed(); Thread.sleep(2000) } }
        thread(isDaemon = true, name = "helper-work") { while (open) { try { if (!linked || paused || !step()) Thread.sleep(1200) } catch (e: Exception) { lost(e); Thread.sleep(2000) } } }
    }
    private fun lost(e: Exception) { if (!open) return; linked = false; link = null; state = if (e is EngineError) e.message!! else "Cannot reach the main computer. Trying again…" }

    private fun ask(what: String, body: ByteArray = ByteArray(0), f: JsonObjectBuilder.() -> Unit = {}): Pair<JsonObject, ByteArray> {
        var fresh = false
        val l = link ?: run { fresh = true
            val a = http.send(HttpRequest.newBuilder(URI("$base/splatter")).timeout(Duration.ofSeconds(6)).build(), HttpResponse.BodyHandlers.ofString()); val j = try { Json.parseToJsonElement(a.body()).jsonObject } catch (e: Exception) { throw EngineError("That address is not a Splatter fleet.") }
            Triple(link?.first ?: Seal(code, j.s("hub")), j.s("session"), j.s("name")).also { link = it }
        }
        val q = l.first.lock(buildJsonObject { put("do", what); put("id", id); put("time", System.currentTimeMillis() + ahead); f() }, body, "ask:${l.second}")
        val a = http.send(HttpRequest.newBuilder(URI("$base/fleet")).timeout(Duration.ofSeconds(60)).POST(HttpRequest.BodyPublishers.ofByteArray(q)).build(), HttpResponse.BodyHandlers.ofByteArray())
        if (a.statusCode() == 403) { link = null; throw if (fresh) EngineError("The fleet code is not right. Check it on the main computer.") else IOException("the main computer started again") }
        val r = l.first.unlock(a.body(), "answer:${hex(q.copyOf(12))}") ?: throw IOException("unreadable")
        r.first["time"]?.jsonPrimitive?.longOrNull?.let { ahead = it - System.currentTimeMillis() }
        r.first["error"]?.jsonPrimitive?.contentOrNull?.let { throw if (it == "join") Rejoin() else EngineError(it) }; return r
    }
    private class Rejoin : IOException("join")
    private fun beat() {
        if (!linked) { ask("join") { put("protocol", PROTOCOL); put("machine", wire.encodeToJsonElement(machine)) }; linked = true; state = "Connected to ${link?.third}" }
        val t = task; val d = doing
        val r = ask("beat") { put("vitals", wire.encodeToJsonElement(vitals)); if (t != null) { put("task", t); put("part", d?.part ?: 0.0); put("step", d?.step ?: "") } }.first
        if (t != null && t == task && r["keep"]?.jsonPrimitive?.boolean == false) keep = false
        paused = r["paused"]?.jsonPrimitive?.booleanOrNull == true; fleet = wire.decodeFromJsonElement(r["fleet"]!!)
    }

    /** Does one piece. False when there was none. */
    private fun step(): Boolean {
        val j = ask("take").first; val t = j["task"]?.jsonPrimitive?.contentOrNull ?: return false; val at = System.nanoTime(); keep = true; task = t; doing = Doing(j.s("title"), j.s("project"), 0.0, "Getting the photos"); changed()
        try {
            wipe(desk); desk.mkdirs(); cache.mkdirs(); val files = j["files"]!!.jsonArray.map { it.jsonObject }; val out = j["out"]!!.jsonArray.map { it.jsonPrimitive.content }
            if ((files.map { it.s("name") } + out).any { !safe(it) }) throw EngineError("The main computer sent an unexpected file name.")
            for (f in files) { if (!keep) return true; place(fetch(f.s("sum"), f["size"]!!.jsonPrimitive.long), File(desk, f.s("name"))) }
            work(j.s("kind"), j["spec"]!!.jsonObject, desk, { !keep || !open }) { p, s -> doing = doing?.copy(part = p, step = s) }
            if (!keep) return true; doing = doing?.copy(part = 1.0, step = "Sending the results")
            for (n in out) { val f = File(desk, n); if (f.length() == 0L) throw EngineError("This piece produced no results."); RandomAccessFile(f, "r").use { r -> var p = 0L; val b = ByteArray(CHUNK); while (p < r.length()) { val k = r.read(b); ask("put", b.copyOf(k)) { put("task", t); put("name", n); put("at", p) }; p += k } } }
            ask("done") { put("task", t); put("seconds", (System.nanoTime() - at) / 1e9) }; done++; trouble = null
        } catch (e: EngineError) {
            // "gone" means somebody else finished it first, which is fine.
            if (e.message != "gone" && keep && open) { trouble = e.message; try { ask("fail") { put("task", t); put("why", e.message ?: "It failed.") } } catch (x: Exception) { } }
        } finally { task = null; doing = null; wipe(desk); tidy(); changed() }
        return true
    }
    private fun wipe(f: File) = Here.wipe(f)
    private fun fetch(sum: String, size: Long): File {
        if (!Regex("[0-9a-f]{64}").matches(sum)) throw EngineError("The main computer sent an unexpected file."); val f = File(cache, sum); if (f.length() == size && f.exists()) { f.setLastModified(System.currentTimeMillis()); return f }
        if (cache.usableSpace < size + (2L shl 30)) throw EngineError("This computer's disk is nearly full.")
        val p = File(cache, "$sum.part"); p.outputStream().use { o -> var at = 0L; while (at < size) { val b = ask("get") { put("sum", sum); put("at", at) }.second; if (b.isEmpty()) throw IOException("cut short"); o.write(b); at += b.size } }
        if (sum(p) != sum) { p.delete(); throw IOException("A file arrived damaged.") }; Files.move(p.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING); return f
    }
    /** Keeps the newest 20 GB of photos, as the next piece often needs the same ones. */
    private fun tidy() { var n = 0L; cache.listFiles()?.sortedByDescending { it.lastModified() }?.forEach { n += it.length(); if (n > 20L shl 30) it.delete() } }
    override fun close() { open = false; keep = false; thread(isDaemon = true) { try { if (linked) ask("leave") } catch (e: Exception) { }; Thread.sleep(3000); File(root, ".fleet").deleteRecursively() } }

    companion object {
        /** Looks for main computers on this network. Gives address and name. */
        fun find(seconds: Double = 2.5): List<Pair<String, String>> { val got = LinkedHashMap<String, String>()
            try { DatagramSocket().use { s -> s.broadcast = true; s.soTimeout = 300; val m = "splatter-fleet?".toByteArray(); val end = System.nanoTime() + (seconds * 1e9).toLong(); var sent = 0L; val b = ByteArray(300)
                val to = NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp }.flatMap { it.interfaceAddresses }.mapNotNull { it.broadcast } + InetAddress.getByName("255.255.255.255") + InetAddress.getLoopbackAddress()
                while (System.nanoTime() < end) { if (System.nanoTime() - sent > 8e8) { sent = System.nanoTime(); to.forEach { try { s.send(DatagramPacket(m, m.size, it, FLEET_PORT)) } catch (e: IOException) { } } }
                    try { val p = DatagramPacket(b, b.size); s.receive(p); val a = String(b, 0, p.length).split(':', limit = 3); if (a[0] == "splatter-fleet" && a.size == 3) got["${p.address.hostAddress}:${a[1].toInt()}"] = a[2].take(60) } catch (e: SocketTimeoutException) { } catch (e: NumberFormatException) { } } } } catch (e: IOException) { }
            // The same computer can answer on several addresses. One is enough.
            return got.entries.groupBy { it.value }.map { (n, a) -> (a.firstOrNull { !it.key.startsWith("127.") } ?: a.first()).key to n } }
    }
}

/** The kinds of work a computer will do for another. Anything else is refused. */
fun doPiece(kind: String, spec: JsonObject, desk: File, stopped: () -> Boolean, say: (Double, String) -> Unit) { when (kind) {
    "look", "match", "depth" -> { File(desk, "unit.json").writeText(buildJsonObject { put("kind", kind); put("spec", spec) }.toString()); Here.unit(desk, stopped, say) }
    "splat" -> { val q = SplatQuality.entries.firstOrNull { it.name == spec.s("quality") } ?: throw EngineError("Unknown quality."); val f = Brush.train(File(desk, "data"), q, stopped) { n, s -> say(n.toDouble() / q.steps, "step $n of ${q.steps}, ${(s / 60).toInt()} min so far") }; Files.move(f.toPath(), File(desk, "splat.ply").toPath(), StandardCopyOption.REPLACE_EXISTING) }
    else -> throw EngineError("This version of Splatter cannot do that kind of work.")
} }

/** What this copy of Splatter is in the fleet, remembered between starts. */
object Fleet {
    private val prefs = java.util.prefs.Preferences.userRoot().node("com/bethelfairbanks/kite/fleet")
    val ticks = mutableIntStateOf(0)
    var hub by mutableStateOf<Hub?>(null); private set
    var helper by mutableStateOf<Helper?>(null); private set
    /** The last few minutes of each computer, for the small graphs. */
    val past = ConcurrentHashMap<String, List<Vitals>>()
    var splatsOn: String get() = prefs.get("splats", ""); set(v) { prefs.put("splats", v); tick() }
    private val me: String get() = prefs.get("me", "").ifEmpty { UUID.randomUUID().toString().also { prefs.put("me", it) } }
    val lastCode: String get() = prefs.get("code-used", ""); val lastAddress: String get() = prefs.get("address", "")
    private fun tick() { (hub?.view() ?: helper?.fleet)?.members?.forEach { m -> if (m.online) past.merge(m.id, listOf(m.vitals)) { a, b -> if (a.last() == b.last()) a else (a + b).takeLast(90) } }; java.awt.EventQueue.invokeLater { ticks.intValue++ } }

    fun startHub() { helper?.close(); helper = null; if (hub == null) hub = Hub(prefs.get("code", "").ifEmpty { Code.make().also { prefs.put("code", it) } }, App.library.root, id = prefs.get("hub", "").ifEmpty { UUID.randomUUID().toString().take(12).also { prefs.put("hub", it) } }, changed = ::tick); prefs.put("role", "hub") }
    fun stopHub() { hub?.close(); hub = null; past.clear(); prefs.put("role", "") }
    /** A new code shuts out every computer that knows the old one. */
    fun newCode() { hub?.close(); hub = null; prefs.put("code", Code.make()); startHub() }
    fun startHelper(code: String, address: String, keep: Boolean = true) { hub?.close(); hub = null; helper?.close(); past.clear(); if (keep) { prefs.put("role", "helper"); prefs.put("code-used", Code.show(code)); prefs.put("address", address) }; helper = Helper(code, address, App.library.root, me, changed = ::tick) }
    fun stopHelper() { helper?.close(); helper = null; past.clear(); prefs.put("role", "") }
    fun restore() { when (prefs.get("role", "")) { "hub" -> startHub(); "helper" -> if (Code.whole(lastCode) && lastAddress.isNotEmpty()) startHelper(lastCode, lastAddress) } }
    /** The fleet, when there is somebody else in it to help. */
    val ready: Hub? get() = hub?.takeIf { it.helpers > 0 }
}
