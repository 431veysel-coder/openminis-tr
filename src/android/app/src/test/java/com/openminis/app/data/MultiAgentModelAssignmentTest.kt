package com.openminis.app.data

import com.openminis.app.data.repository.MultiAgentModelAssignment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** [T-role-model-assignment] Üye/ekip → model ataması ve sağlayıcı sınırı. */
class MultiAgentModelAssignmentTest {

    @Test
    fun roleAssignmentWinsOverSlotPoolButExplicitRequestWinsOverRole() {
        val live = setOf("entry-a", "entry-b", "entry-c")
        val roleModels = mapOf("konsey ekibi" to "entry-b", "veri mühendisi" to "entry-c")

        // Ekip ataması (küçük harfe normalize edilmiş anahtar)
        assertEquals(
            "entry-b",
            MultiAgentModelAssignment.resolveRoleModelId(
                role = "Konsey Başkanı", teamName = "Konsey Ekibi",
                roleModels = roleModels, liveIds = live, requested = null,
            ),
        )
        // Açık istek her şeyi yener
        assertEquals(
            "entry-a",
            MultiAgentModelAssignment.resolveRoleModelId(
                role = "Konsey Başkanı", teamName = "Konsey Ekibi",
                roleModels = roleModels, liveIds = live, requested = "entry-a",
            ),
        )
        // Ataması olmayan rol → null (çağıran slot havuzuna düşer)
        assertNull(
            MultiAgentModelAssignment.resolveRoleModelId(
                role = "Sekreter Asistan", teamName = "Ürün Ekibi",
                roleModels = roleModels, liveIds = live, requested = null,
            ),
        )
        // Silinmiş model kaydına işaret eden atama yok sayılır
        assertNull(
            MultiAgentModelAssignment.resolveRoleModelId(
                role = "Konsey Başkanı", teamName = "Konsey Ekibi",
                roleModels = mapOf("konsey ekibi" to "gone"), liveIds = live, requested = null,
            ),
        )
    }

    @Test
    fun sameModelNameOnDifferentKeysStaysDistinctByEntryId() {
        // Aynı sağlayıcıya ait 3 anahtar = 3 ayrı model kaydı (farklı uuid).
        // Atama uuid ile yapıldığı için aynı adlı modelin kopyaları karışmaz.
        val roleModels = mapOf(
            "ekip 1" to "uuid-key-1",
            "ekip 2" to "uuid-key-2",
            "ekip 3" to "uuid-key-3",
        )
        val live = setOf("uuid-key-1", "uuid-key-2", "uuid-key-3")
        assertEquals("uuid-key-1", MultiAgentModelAssignment.resolveRoleModelId(null, "Ekip 1", roleModels, live, null))
        assertEquals("uuid-key-2", MultiAgentModelAssignment.resolveRoleModelId(null, "Ekip 2", roleModels, live, null))
        assertEquals("uuid-key-3", MultiAgentModelAssignment.resolveRoleModelId(null, "Ekip 3", roleModels, live, null))
    }

    @Test
    fun providerCapFallsBackAndDetectsSaturation() {
        val caps = mapOf("prov-nvidia-key1" to 1, "prov-nvidia-key2" to 3)
        assertEquals(1, MultiAgentModelAssignment.providerCap(caps, "prov-nvidia-key1", 8))
        assertEquals(8, MultiAgentModelAssignment.providerCap(caps, "prov-other", 8))
        assertEquals(8, MultiAgentModelAssignment.providerCap(caps, null, 8))

        val inFlight = mapOf("prov-nvidia-key1" to 1, "prov-nvidia-key2" to 2)
        assertTrue(MultiAgentModelAssignment.providerSaturated(inFlight, "prov-nvidia-key1", caps, 8))
        assertFalse(MultiAgentModelAssignment.providerSaturated(inFlight, "prov-nvidia-key2", caps, 8))
        // Anahtarı olmayan (sınırsız) sağlayıcı doymaz
        assertFalse(MultiAgentModelAssignment.providerSaturated(inFlight, null, caps, 8))
    }

    @Test
    fun pickSlotSkipsSaturatedProviders() {
        val slots = listOf("e1", "e2", "e3")
        val providerOf = mapOf("e1" to "prov-1", "e2" to "prov-2", "e3" to "prov-1")
        val caps = mapOf("prov-1" to 1, "prov-2" to 2)
        val inFlight = mapOf("prov-1" to 1) // prov-1 dolu, prov-2 müsait
        assertEquals(
            "e2",
            MultiAgentModelAssignment.pickSlotSkippingSaturated(
                slots, 0, { providerOf[it] }, inFlight, caps, 8,
            ),
        )
        // Hepsi doluysa yine sıradaki yuva döner (lane tümden reddedilmez)
        val allFull = mapOf("prov-1" to 1, "prov-2" to 2)
        assertEquals(
            "e1",
            MultiAgentModelAssignment.pickSlotSkippingSaturated(
                slots, 0, { providerOf[it] }, allFull, caps, 8,
            ),
        )
        assertNull(MultiAgentModelAssignment.pickSlotSkippingSaturated(emptyList(), 0, { null }, emptyMap(), emptyMap(), 8))
    }

    @Test
    fun jsonRoundTripKeepsEntries() {
        val m = mapOf("konsey ekibi" to "id-1", "tartışma ekibi" to "id-2")
        assertEquals(m, MultiAgentModelAssignment.fromJson(MultiAgentModelAssignment.toJson(m)))
        assertEquals(emptyMap<String, String>(), MultiAgentModelAssignment.fromJson(null))
        assertEquals(emptyMap<String, String>(), MultiAgentModelAssignment.fromJson("not json"))
        val c = mapOf("prov-1" to 2)
        assertEquals(c, MultiAgentModelAssignment.intMapFromJson(MultiAgentModelAssignment.intMapToJson(c)))
    }
}
