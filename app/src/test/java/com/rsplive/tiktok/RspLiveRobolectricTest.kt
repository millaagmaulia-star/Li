package com.rsplive.tiktok

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RspLiveRobolectricTest {

    @Test
    fun appNameMatchesRspLiveTiktok() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("rspLive tiktok", appName)
    }

    @Test
    fun allFourDspPresetsAreIndexedSequentially() {
        val presets = DspPreset.entries
        assertEquals(4, presets.size)
        assertEquals(0, DspPreset.LIVE_POP_BALLAD.index)
        assertEquals(1, DspPreset.POWER_ROCK_DANGDUT.index)
        assertEquals(2, DspPreset.PODCAST_NGOBROL.index)
        assertEquals(3, DspPreset.KARAOKE_HALL.index)
    }
}
