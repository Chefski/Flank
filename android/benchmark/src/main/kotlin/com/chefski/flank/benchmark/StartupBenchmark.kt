package com.chefski.flank.benchmark

import androidx.benchmark.macro.BaselineProfileMode
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import org.junit.Rule
import org.junit.Test

/** How fast the app starts and scrolls, with its profile and without. */
class StartupBenchmark {
    @get:Rule val rule = MacrobenchmarkRule()

    @Test fun startWithProfile() = measureStart(CompilationMode.Partial(BaselineProfileMode.Require))
    @Test fun startWithoutProfile() = measureStart(CompilationMode.None())
    @Test fun scrollWithProfile() = measureScroll(CompilationMode.Partial(BaselineProfileMode.Require))
    @Test fun scrollWithoutProfile() = measureScroll(CompilationMode.None())

    private fun measureStart(compilation: CompilationMode) = rule.measureRepeated(
        Flank, listOf(StartupTimingMetric()), compilation, StartupMode.COLD, iterations = 8,
    ) {
        pressHome()
        startActivityAndWait()
    }

    private fun measureScroll(compilation: CompilationMode) = rule.measureRepeated(
        Flank, listOf(FrameTimingMetric()), compilation, StartupMode.WARM, iterations = 5, setupBlock = { start() },
    ) { scrollList() }
}
