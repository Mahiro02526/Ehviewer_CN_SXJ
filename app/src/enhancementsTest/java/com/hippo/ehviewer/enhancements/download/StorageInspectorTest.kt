package com.hippo.ehviewer.enhancements.download

import com.hippo.ehviewer.dao.DownloadInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class StorageInspectorTest {

    @Test
    fun formatBytes_formatsAllUnitsCleanly() {
        assertEquals("0 B", StorageInspector.formatBytes(-10L))
        assertEquals("0 B", StorageInspector.formatBytes(0L))
        assertEquals("512 B", StorageInspector.formatBytes(512L))
        assertEquals("1.5 KB", StorageInspector.formatBytes(1536L))
        assertEquals("25.0 MB", StorageInspector.formatBytes(25L * 1024L * 1024L))
        assertEquals("1.50 GB", StorageInspector.formatBytes(1536L * 1024L * 1024L))
    }

    @Test
    fun measureAndDeleteDirectoryContents_handlesNestedFilesAndKeepsRoot() {
        val root = Files.createTempDirectory("eh_storage_test").toFile()
        try {
            val sub = File(root, "nested").apply { mkdirs() }
            File(root, "a.bin").writeBytes(ByteArray(1200))
            File(sub, "b.bin").writeBytes(ByteArray(800))

            assertEquals(2000L, StorageInspector.measureDirectoryBytes(root))

            val freed = StorageInspector.deleteDirectoryContents(root)
            assertEquals(2000L, freed)
            assertTrue(root.exists() && root.isDirectory)
            assertEquals(0L, StorageInspector.measureDirectoryBytes(root))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun collectFailedDownloadGids_selectsOnlyNonArchiveFailedDownloads() {
        val failedNormal = DownloadInfo().apply {
            gid = 1001L
            state = DownloadInfo.STATE_FAILED
            archiveUri = null
        }
        val failedArchive = DownloadInfo().apply {
            gid = 1002L
            state = DownloadInfo.STATE_FAILED
            archiveUri = "content://archive/1002.zip"
        }
        val finished = DownloadInfo().apply {
            gid = 1003L
            state = DownloadInfo.STATE_FINISH
            archiveUri = null
        }
        val failedNormal2 = DownloadInfo().apply {
            gid = 1004L
            state = DownloadInfo.STATE_FAILED
            archiveUri = null
        }

        val gids = DownloadQueueEnhancements.collectFailedDownloadGids(
            listOf(failedNormal, failedArchive, finished, failedNormal2)
        )
        assertEquals(2, gids.size())
        assertEquals(1001L, gids.get(0))
        assertEquals(1004L, gids.get(1))
    }
}
