package com.memory.connect

import com.memory.connect.extract.buildSuArguments
import com.memory.connect.extract.buildKeystoreDecryptScript
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExtractionCommandTest {
    @Test
    fun rootCommandsAlwaysEnterGlobalMountNamespace() {
        assertEquals(
            listOf("-M", "-c", "id"),
            buildSuArguments("id"),
        )
    }

    @Test
    fun keystoreHelperSwitchesToXiaobuUidWithoutAndroidUnsupportedChrootOptions() {
        val script = buildKeystoreDecryptScript(
            dexPath = "/data/user/0/com.memory.connect/files/helper/DecryptDek.dex",
            ivHex = "01".repeat(12),
            cipherHex = "02".repeat(48),
            xiaobuUid = "10123",
            remote = "/data/local/tmp/memory-connect-abc123",
        )

        assertFalse(script.contains("chroot --userspec"))
        assertFalse(script.contains("HOST_ROOT"))
        assertTrue(script.contains("APP_PROCESS=/system/bin/app_process64"))
        assertTrue(script.contains("APP_PROCESS=/system/bin/app_process"))
        assertTrue(script.contains("exec \$APP_PROCESS /system/bin DecryptDek"))
        assertTrue(script.contains("\"\$SU\" -M -c "))
        assertTrue(script.contains("\" 10123"))
        assertTrue(script.contains("chown -R 10123:10123"))
    }
}
