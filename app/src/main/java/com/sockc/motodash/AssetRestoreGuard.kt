package com.sockc.motodash
import android.content.Context

/** A partially restored multi-store backup must never become a capture target.
 * Retrying the exact same validated file is idempotent; another file is refused.
 * The local marker is not a migration receipt or a vehicle authorization. */
internal object AssetRestoreGuard{
    private const val FILE="asset_restore_local"
    private const val KEY="pending_stream_sha"
    private fun prefs(c:Context)=c.getSharedPreferences(FILE,Context.MODE_PRIVATE)
    fun pending(c:Context)=prefs(c).getString(KEY,null)
    fun begin(c:Context,sha:String){
        require(AssetRules.validPack(sha))
        val old=pending(c);require(old==null||old==sha){"上次资产恢复未完成，请重新选择同一个备份文件"}
        check(prefs(c).edit().putString(KEY,sha).commit())
    }
    fun complete(c:Context,sha:String){
        require(pending(c)==sha)
        check(prefs(c).edit().remove(KEY).commit())
    }
}
