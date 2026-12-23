package com.rrajath.grove.testing

import com.rrajath.grove.vault.VaultBackend
import com.rrajath.grove.vault.VaultConfig

/** The `GroveSettings.vaults` of an install whose vault is the folder at [treeUri]. */
fun localVaults(treeUri: String): List<VaultConfig> =
    listOf(VaultConfig(id = "test-vault", name = "vault", backend = VaultBackend.Local(treeUri)))
