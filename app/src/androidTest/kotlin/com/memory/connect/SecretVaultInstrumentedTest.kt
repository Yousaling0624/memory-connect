package com.memory.connect

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.memory.connect.data.SecretVault
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SecretVaultInstrumentedTest {
    @Test
    fun androidKeystoreRoundTripAndTamperDetection() {
        val vault = SecretVault()
        val plain = "mc_pat_android-keystore-probe".toByteArray()

        val encoded = vault.encrypt(plain)
        assertFalse(String(encoded.toByteArray(), Charsets.UTF_8).contains("mc_pat_"))
        assertArrayEquals(plain, vault.decrypt(encoded))

        val tampered = encoded.toCharArray()
        tampered[tampered.lastIndex] = if (tampered.last() == 'A') 'B' else 'A'
        assertThrows(Exception::class.java) {
            vault.decrypt(String(tampered))
        }
    }
}
