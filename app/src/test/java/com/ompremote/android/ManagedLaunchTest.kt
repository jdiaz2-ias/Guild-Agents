package com.ompremote.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ManagedLaunchTest {
    @Test
    fun preservesSelectedFolderAndProviderQualifiedModel() {
        val folder = "Team's \$repo/Proyecto"
        val model = "gateway/org/model:0"
        val launch = checkNotNull(ManagedLaunch.parse("~/Documents/$folder", model))
        assertEquals(folder, launch.relativeWorkspace)
        assertEquals(model, launch.model)
        assertEquals("", ManagedLaunch.parse("~/Documents", model)?.relativeWorkspace)
    }

    @Test
    fun rejectsIncompleteLegacyProfilesAndPathsOutsideDocuments() {
        for (workspace in listOf("", "/tmp", "~/Documents-other", "~/Documents/../Outside", "~/Documents//Sub", "~/Documents/./Sub")) {
            assertNull(workspace, ManagedLaunch.parse(workspace, "provider/chat"))
        }
        for (model in listOf("", "chat", "provider/", "provider/chat\n", "-provider/chat")) {
            assertNull(model, ManagedLaunch.parse("~/Documents", model))
        }
    }
}
