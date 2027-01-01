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
    private fun rejectionKey(key:String)=key+"_jk_identity_rejected"
    private fun modelKey(key:String)=key+"_jk_model"
    private fun hardwareKey(key:String)=key+"_jk_hardware"
    private fun softwareKey(key:String)=key+"_jk_software"
    private fun preferences(c:Context)=c.getSharedPreferences("motodash",Context.MODE_PRIVATE)
    fun blockedJkReason(c:Context,address:String?):String?{
        if(address==null)return null
        return preferences(c).getString(rejectionKey(key(address,device(c,address))),null)?.takeIf{JkIdentityRefusal.recognized(it)}
    }
    fun rejectJk(c:Context,address:String,reason:String):Boolean=
        JkIdentityRefusal.recognized(reason)&&preferences(c).edit().putString(rejectionKey(key(address,device(c,address))),reason).commit()
    fun clearJkRefusal(c:Context,address:String):Boolean{
        val p=preferences(c);val k=rejectionKey(key(address,device(c,address)))
        return !p.contains(k)||p.edit().remove(k).commit()
    }
    private fun safeInfo(model:String?,hw:String?,sw:String?,variant:JkVariant?):JkDeviceInfo?{
        if(model==null||hw==null||sw==null||variant==null)return null
        fun printable(v:String,n:Int)=v.length in 1..n&&v.all{it.code in 32..126}
        if(!printable(model,16)||!printable(hw,8)||!printable(sw,8))return null
        val major=sw.substringBefore('.').toIntOrNull()?:return null
        if(major !in 6..19||(if(major>=11)JkVariant.JK02_32S else JkVariant.JK02_24S)!=variant)return null
        return JkDeviceInfo(model,hw,sw,variant)
    }
    /** Last confirmed non-sensitive identity; no raw response fields or
     * credentials. Scoped to the exact saved hardware identity. */
    fun savedJkIdentity(c:Context,address:String?):JkDeviceInfo?{
        if(address==null||saved(c,address)!=BmsFamily.JK)return null
        val k=key(address,device(c,address));val p=preferences(c)
        if(parse(p.getString(lockKey(k),null))!=BmsFamily.JK)return null
        return safeInfo(p.getString(modelKey(k),null),p.getString(hardwareKey(k),null),p.getString(softwareKey(k),null),variant(p.getString(variantLockKey(k),null)))
    }
    internal fun sameJkHardware(old:JkDeviceInfo?,reported:JkDeviceInfo)=
        old==null||old.model==reported.model&&old.hardwareVersion==reported.hardwareVersion&&old.variant==reported.variant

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
    fun markVerified(c:Context,address:String,family:BmsFamily,jkVariant:JkVariant?=null,jkInfo:JkDeviceInfo?=null):Boolean {
        val d=device(c,address)
        val p=c.getSharedPreferences("motodash",Context.MODE_PRIVATE)
        val k=key(address,d)
        if(saved(c,address)!=family)return false
        val existing=parse(p.getString(lockKey(k),null))
        if(family!=BmsFamily.JK)return existing==family||existing==null&&p.edit().putString(lockKey(k),family.name).commit()
        val resolved=jkVariant?:return false
        val info=jkInfo?.takeIf{it.variant==resolved}?:return false
        if(safeInfo(info.model,info.hardwareVersion,info.softwareVersion,info.variant)==null||!sameJkHardware(savedJkIdentity(c,address),info))return false
        if(existing!=null&&existing!=family)return false
        val canonicalVariant=d?.protocol?.let(::variant)
        val verifiedVariant=variant(p.getString(variantLockKey(k),null))
        val configuredVariant=variant(p.getString(variantKey(k),null))
        if(!admitsVariant(canonicalVariant,verifiedVariant,resolved)||configuredVariant?.let{it!=resolved}==true)return false
        if(existing==family&&verifiedVariant==resolved&&savedJkIdentity(c,address)==info)return true
        return p.edit().putString(lockKey(k),family.name).putString(variantLockKey(k),resolved.name).putString(variantKey(k),resolved.name)
            .putString(modelKey(k),info.model).putString(hardwareKey(k),info.hardwareVersion).putString(softwareKey(k),info.softwareVersion).commit()
    }
}

/** Current chosen source's last verified display metadata, never a live claim. */
internal fun Dashboard.withSavedJkIdentity(c:Context,address:String?):Dashboard{
    if(bmsFamily!=BmsFamily.JK)return copy(bmsJkIdentityHistorical=false,bmsJkRefusal=null)
    val i=BmsDeviceProfile.savedJkIdentity(c,address)
    return copy(bmsModel=i?.model,bmsHardwareVersion=i?.hardwareVersion,bmsSoftwareVersion=i?.softwareVersion,
        bmsJkVariant=i?.variant?.name?:bmsJkVariant,bmsJkIdentityHistorical=i!=null,bmsJkRefusal=BmsDeviceProfile.blockedJkReason(c,address))
}
