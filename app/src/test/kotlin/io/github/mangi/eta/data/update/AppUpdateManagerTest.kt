package io.github.mangi.eta.data.update

import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateManagerTest {

    private class FakeAppUpdateStore(
        override var lastSuccessfulCheckMs: Long = 0L,
        override var dismissedVersionCode: Long = 0L,
        override var dismissedVersionName: String = "",
    ) : AppUpdateStore

    private fun sampleRelease(
        version: String = "4.3.0",
        versionCode: Long = 2026120802L,
    ) = AppLatestRelease(
        version = version,
        url = "https://github.com/buanys/Eta/releases/tag/v$version",
        changelog = "测试更新说明",
        versionCode = versionCode,
    )

    @Test
    fun silentCheckSkipsWithinCooldown() = runBlocking {
        var now = 1_000_000L
        var fetchCalls = 0
        val store = FakeAppUpdateStore(lastSuccessfulCheckMs = now - 60_000L)
        val controller = AppUpdateController(
            store = store,
            fetcher = {
                fetchCalls += 1
                sampleRelease()
            },
            clock = { now },
            ioDispatcher = Dispatchers.Unconfined,
        )

        controller.checkSilentlyIfDue("4.2.1", 2026120801L)

        assertEquals(0, fetchCalls)
        assertFalse(controller.stateFlow.value.showBadge)
        assertNull(controller.stateFlow.value.availableRelease)
    }

    @Test
    fun silentCheckFailureSwallowsErrorAndStopsRetryInProcess() = runBlocking {
        var now = 10_000_000L
        var fetchCalls = 0
        val store = FakeAppUpdateStore(lastSuccessfulCheckMs = 0L)
        val controller = AppUpdateController(
            store = store,
            fetcher = {
                fetchCalls += 1
                throw IOException("network down")
            },
            clock = { now },
            ioDispatcher = Dispatchers.Unconfined,
        )

        controller.checkSilentlyIfDue("4.2.1", 2026120801L)
        now += 60_000L
        controller.checkSilentlyIfDue("4.2.1", 2026120801L)

        assertEquals(1, fetchCalls)
        assertEquals(0L, store.lastSuccessfulCheckMs)
        assertFalse(controller.stateFlow.value.showBadge)
    }

    @Test
    fun silentCheckShowsBadgeWhenNewerAndDismissHidesUntilHigherVersion() = runBlocking {
        var now = 100_000_000L
        var latest = sampleRelease(version = "4.3.0", versionCode = 2026120802L)
        val store = FakeAppUpdateStore()
        val controller = AppUpdateController(
            store = store,
            fetcher = { latest },
            clock = { now },
            ioDispatcher = Dispatchers.Unconfined,
        )

        controller.checkSilentlyIfDue("4.2.1", 2026120801L)
        assertTrue(controller.stateFlow.value.showBadge)
        assertEquals("4.3.0", controller.stateFlow.value.availableRelease?.version)
        assertEquals(now, store.lastSuccessfulCheckMs)

        controller.dismissUpdate(latest)
        assertFalse(controller.stateFlow.value.showBadge)
        // 暂不提醒后仍保留 availableRelease 供设置页展示提示与点击弹窗
        assertEquals("4.3.0", controller.stateFlow.value.availableRelease?.version)

        // 手动再查同版本，红点依然保持克制不重复亮起
        now += 1_000L
        val sameResult = controller.checkManually("4.2.1", 2026120801L)
        assertTrue(sameResult is ManualUpdateCheckResult.Available)
        assertFalse(controller.stateFlow.value.showBadge)

        // 若线上发布更高版本，红点重新点亮
        latest = sampleRelease(version = "4.3.1", versionCode = 2026120803L)
        now += 1_000L
        val nextResult = controller.checkManually("4.2.1", 2026120801L)
        assertTrue(nextResult is ManualUpdateCheckResult.Available)
        assertTrue(controller.stateFlow.value.showBadge)
        assertEquals("4.3.1", controller.stateFlow.value.availableRelease?.version)
    }

    @Test
    fun manualCheckUpToDateClearsExistingBadge() = runBlocking {
        var latest = sampleRelease(version = "4.3.0", versionCode = 2026120802L)
        val store = FakeAppUpdateStore()
        val controller = AppUpdateController(
            store = store,
            fetcher = { latest },
            clock = { 10_000L },
            ioDispatcher = Dispatchers.Unconfined,
        )

        controller.checkSilentlyIfDue("4.2.1", 2026120801L)
        assertTrue(controller.stateFlow.value.showBadge)

        latest = sampleRelease(version = "4.2.1", versionCode = 2026120801L)
        val result = controller.checkManually("4.2.1", 2026120801L)
        assertEquals(ManualUpdateCheckResult.UpToDate, result)
        assertFalse(controller.stateFlow.value.showBadge)
        assertNull(controller.stateFlow.value.availableRelease)
    }
}
