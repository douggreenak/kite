import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kite.desktop.*
import kotlin.test.*
import kotlinx.serialization.json.*

/** A real main computer and real helpers, talking over the network of this computer. The work itself is pretend. */
class FleetTest {
    private val root = createTempDirectory(); private val open = ArrayList<AutoCloseable>()
    private fun createTempDirectory() = kotlin.io.path.createTempDirectory("fleet").toFile()
    @AfterTest fun end() { open.forEach { it.close() }; root.deleteRecursively() }
    private fun hub(code: String = Code.make()) = Hub(code, File(root, "hub").apply { mkdirs() }, 0).also { open += it }
    private fun machine(n: String) = Meter.machine.copy(name = n)
    private fun helper(h: Hub, n: String, code: String = h.code, work: (String, JsonObject, File, () -> Boolean, (Double, String) -> Unit) -> Unit = { _, _, d, _, _ -> upper(d) }) = Helper(code, "127.0.0.1:${h.port}", File(root, n), "helper-$n", machine(n), {}, work).also { open += it }
    private fun upper(d: File) { File(d, "out.txt").writeText(File(d, "a/in.txt").readText().uppercase()) }
    private fun wait(what: String, s: Int = 20, f: () -> Boolean) { val end = System.nanoTime() + s * 1_000_000_000L; while (!f()) { if (System.nanoTime() > end) fail("Waited too long for $what"); Thread.sleep(50) } }
    private fun pieces(work: File, n: Int) = (0 until n).map { i -> File(work, "in/$i.txt").apply { parentFile.mkdirs(); writeText("piece $i ".repeat(50)) }; Piece("p$i", "look", "Test work", 1.0, mapOf("a/in.txt" to "in/$i.txt"), mapOf("out.txt" to "out/$i.txt")) }
    private fun right(work: File, n: Int) = (0 until n).forEach { assertEquals("PIECE $it ".repeat(50), File(work, "out/$it.txt").readText()) }

    @Test fun everyoneSharesTheWork() {
        val h = hub(); val a = helper(h, "ann") { _, _, d, _, _ -> Thread.sleep(60); upper(d) }; val b = helper(h, "ben") { _, _, d, _, _ -> Thread.sleep(60); upper(d) }; wait("both helpers") { h.helpers == 2 }
        val w = File(root, "w1"); val said = ArrayList<String>(); h.run(w, pieces(w, 40), "Farm", { false }, null, { _, t -> said += t }) { _, d, _, _ -> Thread.sleep(150); upper(d) }
        right(w, 40); assertTrue(a.done > 3 && b.done > 3, "ann ${a.done}, ben ${b.done}"); assertTrue(h.view().members.first { it.here }.done > 0); assertTrue(said.any { "3 computers" in it }, "$said")
        wait("their readings") { h.view().members.all { it.vitals.memoryAll > 0 } && a.fleet.members.size == 3 && a.fleet.members.single { it.here }.machine.name == "ann" }
    }

    /** Waits for a helper on another computer. Set KITE_FLEET_CODE, then run Splatter there with --helper CODE ADDRESS. */
    @Test fun aHelperOnAnotherComputer() { val code = System.getenv("KITE_FLEET_CODE") ?: return; val h = Hub(code, File(root, "hub").apply { mkdirs() }).also { open += it }; println("waiting at ${h.addresses} port ${h.port}")
        wait("a helper", 120) { h.view().members.any { !it.here && it.vitals.cpu > 0 && it.vitals.memoryAll > 0 } }; val m = h.view().members.single { !it.here }; println("${m.machine}\n${m.vitals}"); assertNotEquals(Meter.machine.name, m.machine.name) }

    @Test fun aWrongCodeIsRefused() { val h = hub(); val x = helper(h, "eve", Code.make()); wait("the answer") { "code is not right" in x.state }; assertEquals(0, h.helpers); assertFalse(x.linked) }

    @Test fun aHelperThatVanishesLosesNothing() {
        val h = hub(); val stuck = AtomicBoolean(); val a = helper(h, "ann") { _, _, _, stop, _ -> stuck.set(true); while (!stop()) Thread.sleep(20) }; wait("the helper") { h.helpers == 1 }
        val w = File(root, "w2"); kotlin.concurrent.thread { wait("it to start") { stuck.get() }; a.close() }
        h.run(w, pieces(w, 6), "Farm", { false }, null, { _, _ -> }) { _, d, _, _ -> while (!stuck.get()) Thread.sleep(20); upper(d) }; right(w, 6)
    }

    @Test fun aHelperThatKeepsFailingIsPaused() {
        val h = hub(); val a = helper(h, "bad") { _, _, _, _, _ -> throw EngineError("The disk is full.") }; wait("the helper") { h.helpers == 1 }
        val w = File(root, "w3"); h.run(w, pieces(w, 12), "Farm", { false }, null, { _, _ -> }) { _, d, _, _ -> Thread.sleep(300); upper(d) }; right(w, 12)
        val m = h.view().members.first { !it.here }; assertTrue(m.paused); assertEquals("The disk is full.", m.trouble); assertEquals(0, a.done); wait("it to know") { a.paused }
    }

    @Test fun aSlowHelperIsOvertaken() {
        val h = hub(); val n = AtomicInteger(); helper(h, "slow") { _, _, d, stop, _ -> if (n.incrementAndGet() > 1) { val end = System.nanoTime() + 60_000_000_000L; while (!stop() && System.nanoTime() < end) Thread.sleep(20) }; upper(d) }; wait("the helper") { h.helpers == 1 }
        val w = File(root, "w4"); val t0 = System.nanoTime(); h.run(w, pieces(w, 8), "Farm", { false }, null, { _, _ -> }) { _, d, _, _ -> Thread.sleep(200); upper(d) }; right(w, 8); assertTrue(System.nanoTime() - t0 < 25_000_000_000L)
    }

    @Test fun onePieceCanGoToOneComputer() {
        val h = hub(); val a = helper(h, "gpu"); helper(h, "other"); wait("the helpers") { h.helpers == 2 }; val w = File(root, "w5"); h.run(w, pieces(w, 1), "Farm", { false }, "helper-gpu", { _, _ -> }) { _, _, _, _ -> fail("This computer should not do it.") }; right(w, 1); wait("the count") { a.done == 1 }
    }

    @Test fun badNamesNeverLeaveTheFolder() { val h = hub(); val w = File(root, "w6").apply { mkdirs() }
        for (n in listOf("../x", "/etc/x", "a/../../x", "a\\..\\x", "", "C:x")) assertFailsWith<EngineError>(n) { h.run(w, listOf(Piece("p", "look", "T", 1.0, emptyMap(), mapOf(n to "x"))), "", { false }, null, { _, _ -> }) { _, _, _, _ -> } }
        assertFailsWith<EngineError> { doPiece("shell", JsonObject(emptyMap()), w, { false }) { _, _ -> } } }

    @Test fun messagesCannotBeReadOrReused() { val c = Code.make(); val a = Seal(c, "one"); val m = a.lock(buildJsonObject { put("x", 1) }, "hello".toByteArray(), "ask:s1")
        assertEquals("hello", String(Seal(c.lowercase(), "one").unlock(m, "ask:s1")!!.second)); assertNull(a.unlock(m, "ask:s2")); assertNull(a.unlock(m, "answer:s1")); assertNull(Seal(Code.make(), "one").unlock(m, "ask:s1")); assertNull(Seal(c, "two").unlock(m, "ask:s1")); m[20] = (m[20] + 1).toByte(); assertNull(a.unlock(m, "ask:s1")) }
}
