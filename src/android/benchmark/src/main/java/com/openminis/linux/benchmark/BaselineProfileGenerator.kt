package com.openminis.linux.benchmark

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Generates a baseline profile for Minis Ultra cold start.
 * Run on a physical device / emulator:
 *   ./gradlew :benchmark:connectedReleaseAndroidTest
 * then copy the generated profile into :app src/main/baseline-prof.txt.
 *
 * packageName MUST equal :app's `applicationId` (com.minispro.app —
 * defaultConfig, see app/build.gradle.kts); the value here used to be
 * "com.openminis.linux", which matched no installed package, so the
 * collector would have waited on a process that never starts.
 * scripts/ci/check_baseline_profile.py keeps the two in sync.
 */
@RunWith(AndroidJUnit4::class)
@LargeTest
class BaselineProfileGenerator {
    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun startup() {
        rule.collect(
            packageName = "com.minispro.app",
            includeInStartupProfile = true,
        ) {
            pressHome()
            startActivityAndWait()
        }
    }
}
