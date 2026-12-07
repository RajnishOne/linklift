package com.rjnsdev.linklift.app.storage

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.rjnsdev.linklift.app.PreferenceKeys
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** #55: downloads tracked only in the legacy `download_ids` set must survive the migration. */
@RunWith(AndroidJUnit4::class)
class LegacyDownloadMigrationTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val file = File(context.filesDir, "datastore/legacy_migration_test.preferences_pb")
    private val dataStore = PreferenceDataStoreFactory.create(scope = scope) { file }
    // Separate database file: never touches the app's real download tracking.
    private val database = LinkLiftDatabase.forTest(context, "linklift_migration_test.db")
    private val store = StructuredDownloadStore(database)

    @Before
    fun setUp() = runBlocking { store.clear(); Unit }

    @After
    fun tearDown() = runBlocking {
        database.close()
        context.deleteDatabase("linklift_migration_test.db")
        scope.cancel()
        file.delete()
        Unit
    }

    @Test
    fun legacyIdsWithoutSourceUrlAreKeptAndKeysRemoved() = runBlocking {
        dataStore.edit { prefs ->
            prefs[PreferenceKeys.downloadIds] = setOf("11", "12", "13")
            prefs[PreferenceKeys.downloadSourceUrls] = """{"11":"https://example.com/a"}"""
            prefs[PreferenceKeys.downloadSubfolders] = """{"12":"Music"}"""
        }

        store.migrateFromDataStoreIfNeeded(dataStore)

        val records = store.getAllRecords().associateBy { it.id }
        assertEquals(setOf(11L, 12L, 13L), records.keys)
        assertEquals("https://example.com/a", records[11L]?.sourceUrl)
        assertEquals("Music", records[12L]?.subfolder)
        assertEquals("", records[13L]?.sourceUrl)

        val prefs = dataStore.data.first()
        assertNull(prefs[PreferenceKeys.downloadIds])
        assertNull(prefs[PreferenceKeys.downloadSourceUrls])
        assertNull(prefs[PreferenceKeys.downloadSubfolders])
    }
}
