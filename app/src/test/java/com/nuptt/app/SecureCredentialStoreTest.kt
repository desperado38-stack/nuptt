package com.nuptt.app

import com.nuptt.app.data.AccountVaultCodec
import java.io.IOException
import java.security.KeyStoreException
import java.security.ProviderException
import java.security.UnrecoverableKeyException
import javax.crypto.AEADBadTagException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SecureCredentialStoreTest {

    @Test
    fun permanentCorruption_isDetected() {
        assertTrue(AccountVaultCodec.isPermanentVaultCorruption(AEADBadTagException("bad tag")))
        assertTrue(AccountVaultCodec.isPermanentVaultCorruption(IllegalArgumentException("bad base64")))
        assertTrue(AccountVaultCodec.isPermanentVaultCorruption(UnrecoverableKeyException("gone")))
        assertTrue(
            AccountVaultCodec.isPermanentVaultCorruption(
                RuntimeException("wrapped", AEADBadTagException("bad tag"))
            )
        )
    }

    @Test
    fun permanentKeyLoss_isDetectedOnlyForKeyErrors() {
        assertTrue(AccountVaultCodec.isPermanentKeyLoss(UnrecoverableKeyException("gone")))
        assertTrue(
            AccountVaultCodec.isPermanentKeyLoss(RuntimeException("wrapped", UnrecoverableKeyException("gone")))
        )
        assertFalse(AccountVaultCodec.isPermanentKeyLoss(AEADBadTagException("bad tag")))
    }

    @Test
    fun transientKeyStoreErrors_doNotWipeVault() {
        listOf(
            ProviderException("keystore busy"),
            KeyStoreException("keystore unavailable"),
            IOException("io"),
            IllegalStateException("not ready"),
        ).forEach { error ->
            assertFalse(AccountVaultCodec.isPermanentVaultCorruption(error))
            assertFalse(AccountVaultCodec.isPermanentKeyLoss(error))
        }
    }
}
