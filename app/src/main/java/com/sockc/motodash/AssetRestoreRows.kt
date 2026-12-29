package com.sockc.motodash

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import org.json.JSONArray

/** Version 10 restore uses a temporary on-disk uniqueness index rather than
 * keeping millions of sampling keys in memory. No legacy or production rows
 * are changed during preflight. The caller supplies only fixed schema names. */
internal object AssetRestoreRows{
    fun prepareKeys(db:SQLiteDatabase){
        db.execSQL("CREATE TABLE seen(source TEXT NOT NULL,original_key TEXT NOT NULL,PRIMARY KEY(source,original_key))")
    }
    fun rememberKey(db:SQLiteDatabase,source:String,parts:List<String>){
        require(source.isNotBlank()&&parts.isNotEmpty())
        val value=ContentValues().apply{put("source",source);put("original_key",JSONArray(parts).toString())}
        require(db.insertWithOnConflict("seen",null,value,SQLiteDatabase.CONFLICT_IGNORE)!=-1L){"备份中存在重复原始记录或模型"}
    }
    /** Absent is distinct from equal. A different payload for an existing
     * primary key is an error, never a silently ignored insert. */
    fun exactExisting(db:SQLiteDatabase,table:String,columns:List<String>,types:String,keyColumns:List<String>,v:ContentValues):Boolean{
        return db.rawQuery("SELECT "+columns.joinToString(",")+" FROM "+table+" WHERE "+keyColumns.joinToString(" AND "){"$it=?"},keyColumns.map{requireNotNull(v.getAsString(it))}.toTypedArray()).use{q->
            if(!q.moveToFirst())return@use false
            columns.forEachIndexed{i,key->
                val same=if(v.get(key)==null)q.isNull(i)else if(q.isNull(i))false else when(types[i]){
                    'S','X'->v.getAsString(key)==q.getString(i)
                    'I'->v.getAsLong(key)==q.getLong(i)
                    else->v.getAsDouble(key)==q.getDouble(i)
                }
                require(same){"原始记录主键冲突"}
            }
            require(!q.moveToNext())
            true
        }
    }
}
