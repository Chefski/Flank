package com.chefski.flank.benchmark

import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test

/**
 * Records which code the app runs on the ways through it that everyone takes, so that phones
 * can compile it before the app is first opened. Run it with
 * `./gradlew :app:generateReleaseBaselineProfile` and a phone or emulator attached.
 */
class ProfileGenerator {
    @get:Rule val rule = BaselineProfileRule()

    @Test
    fun startup() = rule.collect(Flank, includeInStartupProfile = true) { start() }

    @Test
    fun everyday() = rule.collect(Flank) {
        start()
        scrollList()
        openTab("Results")
        scrollList()
        openFirstMatch()
        for (tab in listOf("Events", "Rankings", "News", "Search", "Matches")) {
            openTab(tab)
            scrollList()
        }
    }
}

internal const val Flank = "com.chefski.flank"
private const val Patience = 10_000L

internal fun MacrobenchmarkScope.start() {
    pressHome()
    startActivityAndWait()
    // A row of a match says who plays whom.
    device.wait(Until.hasObject(By.descContains(" versus ")), Patience)
}

internal fun MacrobenchmarkScope.scrollList() {
    val list = device.findObject(By.scrollable(true)) ?: return
    // Not from the edge, which would be the system's back gesture.
    list.setGestureMargin(device.displayWidth / 5)
    list.fling(Direction.DOWN)
    device.waitForIdle()
    list.fling(Direction.UP)
    device.waitForIdle()
}

private fun MacrobenchmarkScope.openTab(name: String) {
    (device.findObject(By.desc(name)) ?: device.findObject(By.text(name)))?.click()
    device.waitForIdle()
}

private fun MacrobenchmarkScope.openFirstMatch() {
    device.wait(Until.findObject(By.descStartsWith("Final, ")), Patience)?.click() ?: return
    for (section in listOf("Players", "Rounds")) {
        device.wait(Until.findObject(By.text(section)), Patience)?.click()
        device.waitForIdle()
    }
    device.pressBack()
    device.waitForIdle()
}
