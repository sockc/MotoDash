package com.sockc.motodash

/** RC4 is a closed architecture checkpoint, not permission to expose switching.
 * Runtime activation must be separately reviewed with real data, backup and
 * connection/session switch coordinator. */
internal object AssetActivationPolicy{
    const val QUIESCED_REAL_MIGRATION_VERIFIED=false
    const val ASSET_BACKUP_RESTORE_VERIFIED=false
    const val MUTATION_COORDINATOR_VERIFIED=false
    const val REAL_DEVICE_VERIFIED=false
    const val GLOBAL_READY=QUIESCED_REAL_MIGRATION_VERIFIED&&ASSET_BACKUP_RESTORE_VERIFIED&&MUTATION_COORDINATOR_VERIFIED&&REAL_DEVICE_VERIFIED
    val READY get()=GLOBAL_READY||AssetRuntimeCutover.admitted
}
