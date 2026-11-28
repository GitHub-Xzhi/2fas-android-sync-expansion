package com.twofasapp.feature.syncx.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncxConfigEnabledFlagsTest {

    @Test
    fun `enabling both providers keeps both active`() {
        val config = SyncxConfig()
            .withEnabled(SyncxProvider.WEBDAV, true)
            .withEnabled(SyncxProvider.S3, true)

        assertTrue(config.isEnabled(SyncxProvider.WEBDAV))
        assertTrue(config.isEnabled(SyncxProvider.S3))
        assertEquals(listOf(SyncxProvider.WEBDAV, SyncxProvider.S3), config.enabledProviders())
        assertTrue(config.enabled)
    }

    @Test
    fun `disabling one provider leaves the other active`() {
        val config = SyncxConfig()
            .withEnabled(SyncxProvider.WEBDAV, true)
            .withEnabled(SyncxProvider.S3, true)
            .withEnabled(SyncxProvider.WEBDAV, false)

        assertFalse(config.isEnabled(SyncxProvider.WEBDAV))
        assertTrue(config.isEnabled(SyncxProvider.S3))
        assertTrue(config.enabled)
    }

    @Test
    fun `legacy enabled flag migrates to provider flag`() {
        val legacy = SyncxConfig(enabled = true, provider = SyncxProvider.WEBDAV)
        val migrated = legacy.normalized()

        assertTrue(migrated.isEnabled(SyncxProvider.WEBDAV))
        assertFalse(migrated.isEnabled(SyncxProvider.S3))
        assertTrue(migrated.enabled)
    }

    @Test
    fun `disabling both clears legacy enabled flag`() {
        val config = SyncxConfig()
            .withEnabled(SyncxProvider.WEBDAV, true)
            .withEnabled(SyncxProvider.WEBDAV, false)

        assertFalse(config.enabled)
        assertTrue(config.enabledProviders().isEmpty())
    }
}
