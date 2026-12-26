package kite.core
import kotlin.test.*

class CoverageTest {
    private val shots = (0..10).flatMap { e -> (0..10).map { n -> Shot(at(e * 12.0 - 10, n * 12.0 - 10), 40.0, 0.0, -90.0) } }
    @Test fun denseGridIsGood() { val c = Coverage(square(100.0), shots); assertEquals(1.0, c.good); assertNull(c.gaps()) }
    @Test fun findsTheHole() {
        val c = Coverage(square(100.0), shots.filter { LocalFrame(O).toLocal(it.position).e < 30 })
        assertTrue(c.good < 0.8); val g = c.gaps()!!.map(LocalFrame(O)::toLocal)
        assertTrue(g.minOf { it.e } > 25); assertEquals(100.0, g.maxOf { it.e }, 3.0)
        assertNull(MappingPlanner.plan("a", "Refly", MappingSettings(c.gaps()!!), null, null).error)
    }
    @Test fun noPhotosMeansNoCoverage() = assertEquals(0.0, Coverage(square(50.0), emptyList()).good)
}
