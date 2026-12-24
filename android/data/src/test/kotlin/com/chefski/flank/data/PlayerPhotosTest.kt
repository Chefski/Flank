package com.chefski.flank.data

import com.chefski.flank.data.model.V2TeamRosterMember
import com.chefski.flank.data.model.V3PlayerRef
import com.chefski.flank.data.store.PlayerPhotosStore
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerPhotosTest {
    private val requests = CopyOnWriteArrayList<Int>()
    private var isFailing = false
    private val photos = PlayerPhotosStore { teamId ->
        requests += teamId
        if (isFailing) throw IOException("timeout")
        listOf(
            V2TeamRosterMember(id = "${teamId}1", alias = "a", avatar = "https://owcdn.net/img/$teamId.png"),
            V2TeamRosterMember(id = "${teamId}2", alias = "b", avatar = "https://www.vlr.gg/img/base/ph/sil.png"),
            V2TeamRosterMember(id = "${teamId}3", alias = "c", avatar = ""),
        )
    }

    private fun url(id: Int?) = photos.state.value.url(V3PlayerRef(id = id, name = "a"))
    private fun isPending(teamId: Int?) = photos.state.value.isPending(teamId)

    @Test
    fun takesPhotosFromBothRostersOnce() = runBlocking {
        assertTrue(isPending(1))

        photos.load(listOf(1, 2))
        photos.load(listOf(1, 2))

        assertEquals("https://owcdn.net/img/1.png", url(11))
        assertEquals("https://owcdn.net/img/2.png", url(21))
        assertNull("VLR.GG's silhouette isn't a photo", url(12))
        assertNull(url(13))
        assertNull("Not on the roster", url(99))
        assertNull(url(null))
        assertFalse(isPending(1))
        assertFalse(isPending(null))
        assertEquals(listOf(1, 2), requests.sorted())
    }

    @Test
    fun failedRosterShowsInitialsAndIsTriedAgain() = runBlocking {
        isFailing = true
        photos.load(listOf(1))
        assertFalse(isPending(1))
        assertNull(url(11))

        isFailing = false
        photos.load(listOf(1))
        assertEquals("https://owcdn.net/img/1.png", url(11))
    }
}
