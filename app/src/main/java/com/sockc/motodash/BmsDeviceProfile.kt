package com.sockc.motodash

import android.content.Context
import java.util.Locale

/** An advertisement only suggests a candidate read-only protocol. It never
 * establishes a verified device identity or permits a protocol fallback. */
internal object BmsDiscovery {
    fun hint(name:String):BmsFamily?=when{
        AntReadDriver().matchesAdvertisement(name)->BmsFamily.ANT
        JbdReadDriver().matchesAdvertisement(name)->BmsFamily.JBD
        JkReadDriver().matchesAdvertisement(name)->BmsFamily.JK
        else->null
    }
}

/** Scope the brand choice to the selected hardware asset; legacy users retain
 * their existing per-address configuration without schema migration. */
internal object BmsDeviceProfile {
    fun family(protocol:String):BmsFamily?=when(protocol.trim().uppercase(Locale.ROOT)){
        "ANT","ANT_LEGACY","ANT_BLE"->BmsFamily.ANT
        "JBD","JBD_BLE","JBD_READ_ONLY"->BmsFamily.JBD
        "JK","JK_BLE","JK02_24S","JK02_32S"->BmsFamily.JK
        else->null
    }
    private fun device(c:Context,address:String?):DeviceAsset?{
        if(address==null||!AssetCatalogService.available())return null
        return runCatching{
            val catalog=AssetCatalogService.read(c)?:return null
            catalog.devices.singleOrNull{it.archivedAt==null&&it.kind==HardwareKind.BMS&&it.normalizedAddress==address.uppercase(Locale.ROOT)}
        }.getOrNull()
    }
    fun assetFamily(c:Context,address:String?):BmsFamily?=device(c,address)?.protocol?.let(::family)
    private fun key(address:String,device:DeviceAsset?)="bms_read_family_"+(device?.id?.value?:SessionStore.pack(address.uppercase(Locale.ROOT)))
    private fun parse(raw:String?)=BmsFamily.entries.firstOrNull{it.name==raw}
    private fun lockKey(key:String)=key+"_verified"
    private fun variantKey(key:String)=key+"_jk_variant"
    private fun variantLockKey(key:String)=key+"_jk_variant_verified"
    fun variant(raw:String?):JkVariant?=JkVariant.entries.firstOrNull{it.name==raw?.trim()?.uppercase(Locale.ROOT)}
    fun protocolFor(family:BmsFamily,v:JkVariant?)=if(family==BmsFamily.JK)v?.name?:family.name else family.name
    fun variantTitle(v:JkVariant?)=when(v){JkVariant.JK02_24S->"JK02 24S";JkVariant.JK02_32S->"JK02 32S";null->"自动核验"}
    fun assetVariant(c:Context,address:String?)=device(c,address)?.protocol?.let(::variant)
    fun verifiedVariant(c:Context,address:String?):JkVariant?{
        if(address==null)return null
        val d=device(c,address)
        return variant(c.getSharedPreferences("motodash",Context.MODE_PRIVATE).getString(variantLockKey(key(address,d)),null))
    }
    fun savedVariant(c:Context,address:String?):JkVariant?{
        if(address==null)return null
        val d=device(c,address)
        d?.protocol?.let(::variant)?.let{return it}
        val p=c.getSharedPreferences("motodash",Context.MODE_PRIVATE);val k=key(address,d)
        return variant(p.getString(variantLockKey(k),null))?:variant(p.getString(variantKey(k),null))
    }
    /** A validated layout is frozen together with its family. Manual selection
     * can constrain a fresh link, never bypass a confirmed conflicting layout. */
    internal fun admitsVariant(canonical:JkVariant?,verified:JkVariant?,requested:JkVariant?):Boolean=
        !(canonical!=null&&verified!=null&&canonical!=verified)&&
            (canonical?.let{requested==null||requested==it}?:true)&&
            (verified?.let{requested==null||requested==it}?:true)
    /** Legacy evidence belongs to ANT unless a new RC2 selection was made.
     * A verified source never changes family in place. */
    internal fun locked(canonical:BmsFamily?,verified:BmsFamily?,configured:BmsFamily?,legacyEvidence:Boolean):BmsFamily?=
        canonical?:verified?:BmsFamily.ANT.takeIf{configured==null&&legacyEvidence}
    fun saved(c:Context,address:String?):BmsFamily{
        if(address==null)return BmsFamily.ANT
        val d=device(c,address)
        d?.protocol?.let(::family)?.let{return it}
        val p=c.getSharedPreferences("motodash",Context.MODE_PRIVATE)
        val k=key(address,d)
        return parse(p.getString(lockKey(k),null))?:parse(p.getString(k,null))?:BmsFamily.ANT
    }
    internal fun admits(family:BmsFamily,canonical:BmsFamily?,verified:BmsFamily?,configured:BmsFamily?,legacyAnt:Boolean,unclassifiedHistory:Boolean):Boolean=
        !(canonical!=null&&verified!=null&&canonical!=verified)&&!(canonical==null&&verified==null&&configured==null&&!legacyAnt&&unclassifiedHistory)&&
            (locked(canonical,verified,configured,legacyAnt)?.let{it==family}?:true)
    private fun unclassifiedHistory(c:Context,address:String):Boolean {
        val pack=SessionStore.pack(address)
        if(runCatching{BatterySnapshotStore.read(c,pack)!=null||BatteryEngineStore.load(c,pack)!=null}.getOrDefault(true))return true
        // Old portable backups may restore historical rows without device prefs.
        // An unreadable history is not affirmative proof that this is a new source.
        return runCatching{
            SessionStore.backupAccess(c){d->d.rawQuery("SELECT 1 FROM sessions WHERE pack=? LIMIT 1",arrayOf(pack)).use{it.moveToFirst()}}||
            BmsArchiveStore.backupAccess(c){d->listOf("logs","cells","telemetry").any{table->
                d.rawQuery("SELECT 1 FROM "+table+" WHERE pack=? LIMIT 1",arrayOf(pack)).use{it.moveToFirst()}
            }}
        }.getOrDefault(true)
    }
    /** Persist the selected family before starting transport. A fresh,
     * never-verified RC2 choice may be corrected. Legacy history may not. */
    fun save(c:Context,address:String,family:BmsFamily,jkVariant:JkVariant?=null):Boolean{
        val d=device(c,address)
        val p=c.getSharedPreferences("motodash",Context.MODE_PRIVATE)
        val k=key(address,d)
        val canonical=d?.protocol?.let{BmsDeviceProfile.family(it)}
        val old=parse(p.getString(k,null))
        val verified=parse(p.getString(lockKey(k),null))
        val unclassified=canonical==null&&verified==null&&old==null
        val legacy=unclassified&&(p.getString("address",null)?.equals(address,true)==true||p.contains("ant_channel_"+SessionStore.pack(address)))
        val history=unclassified&&!legacy&&unclassifiedHistory(c,address)
        if(!admits(family,canonical,verified,old,legacy,history))return false
        val lock=locked(canonical,verified,old,legacy)
        if(family!=BmsFamily.JK){
            if(old==family&&verified==lock)return true
            val edit=p.edit().putString(k,family.name)
            if(lock!=null&&canonical==null)edit.putString(lockKey(k),lock.name)
            return edit.commit()
        }
        val canonicalVariant=d?.protocol?.let(::variant)
        val verifiedVariant=variant(p.getString(variantLockKey(k),null))
        if(!admitsVariant(canonicalVariant,verifiedVariant,jkVariant))return false
        val selected=canonicalVariant?:verifiedVariant?:jkVariant
        val edit=p.edit().putString(k,family.name)
        if(lock!=null&&canonical==null)edit.putString(lockKey(k),lock.name)
        if(selected==null)edit.remove(variantKey(k))else edit.putString(variantKey(k),selected.name)
        return edit.commit()
    }
    /** Must be durable before the first valid physical reading is admitted. */
    fun markVerified(c:Context,address:String,family:BmsFamily,jkVariant:JkVariant?=null):Boolean {
        val d=device(c,address)
        val p=c.getSharedPreferences("motodash",Context.MODE_PRIVATE)
        val k=key(address,d)
        if(saved(c,address)!=family)return false
        val existing=parse(p.getString(lockKey(k),null))
        if(family!=BmsFamily.JK)return existing==family||existing==null&&p.edit().putString(lockKey(k),family.name).commit()
        val resolved=jkVariant?:return false
        if(existing!=null&&existing!=family)return false
        val canonicalVariant=d?.protocol?.let(::variant)
        val verifiedVariant=variant(p.getString(variantLockKey(k),null))
        val configuredVariant=variant(p.getString(variantKey(k),null))
        if(!admitsVariant(canonicalVariant,verifiedVariant,resolved)||configuredVariant?.let{it!=resolved}==true)return false
        if(existing==family&&verifiedVariant==resolved)return true
        return p.edit().putString(lockKey(k),family.name).putString(variantLockKey(k),resolved.name).putString(variantKey(k),resolved.name).commit()
    }
}
