package com.redtv.tv.feature.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsTabTest {
    @Test fun freshAndUnknownSelectionsOpenFinished() {
        for (name in listOf(null, "", "OLD")) assertEquals(SettingTab.FINISHED, SettingTab.resume(name))
    }

    @Test fun enteringAnActionGroupDoesNotReplaceThePreviousSafeSelection() {
        for (safe in listOf(SettingTab.SOURCE, SettingTab.FINISHED, SettingTab.ABOUT)) {
            assertEquals(safe, SettingTab.resume(safe.name))
            for (action in listOf(SettingTab.REVIEW, SettingTab.BACKUP, SettingTab.STORAGE)) {
                assertEquals(safe, action.rememberedAfter(safe))
                assertEquals(SettingTab.FINISHED, SettingTab.resume(action.name))
            }
        }
        assertEquals(SettingTab.FINISHED, SettingTab.FINISHED.rememberedAfter(SettingTab.SOURCE))
    }
}
