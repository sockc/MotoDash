package com.sockc.motodash

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID

/** Called once by SQLiteOpenHelper during its existing old-version upgrade
 * transaction. Copy via SQLite queries (not copying a running WAL file),
 * verify all typed rows + schema/indexes + integrity and persist an app-private
 * backup BEFORE additive schema changes. Failure aborts the source transaction. */
internal object CounterEnergyMigration{
    private fun ident(n:String)=n.also{require(it.matches(Regex("[A-Za-z0-9_]+")))}
    // Android may create locale metadata implicitly when opening either DB.
    // It is platform metadata, not an archive/history table, and a duplicate
    // CREATE TABLE would abort otherwise valid upgrades.
    private fun tableNames(db:SQLiteDatabase)=db.rawQuery("SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' AND name<>'android_metadata' ORDER BY name",null).use{q->
        buildList{while(q.moveToNext())add(q.getString(0))}
    }
    private data class Extra(val type:String,val name:String,val sql:String)
    private fun extra(db:SQLiteDatabase)=db.rawQuery("SELECT type,name,sql FROM sqlite_master WHERE type IN ('index','trigger','view') AND sql IS NOT NULL ORDER BY type,name",null).use{q->
        buildList{while(q.moveToNext())add(Extra(q.getString(0),q.getString(1),q.getString(2)))}
    }
    internal fun digest(db:SQLiteDatabase):String{
        val md=MessageDigest.getInstance("SHA-256")
        fun bytes(b:ByteArray){
            md.update(java.nio.ByteBuffer.allocate(4).putInt(b.size).array());md.update(b)
        }
        fun field(s:String)=bytes(s.toByteArray(Charsets.UTF_8))
        field(db.version.toString())
        val tables=tableNames(db)
        for(table in tables){
            field("table");field(table)
            db.rawQuery("SELECT sql FROM sqlite_master WHERE type='table' AND name=?",arrayOf(table)).use{q->check(q.moveToFirst());field(q.getString(0))}
            val pk=db.rawQuery("PRAGMA table_info("+ident(table)+")",null).use{q->
                buildList<Pair<Int,String>>{while(q.moveToNext()){val i=q.getInt(5);if(i>0)add(i to q.getString(1))}}
            }.sortedBy{it.first}.map{ident(it.second)}
            val order=if(pk.isEmpty())"rowid" else pk.joinToString(",")
            db.rawQuery("SELECT * FROM "+ident(table)+" ORDER BY "+order,null).use{q->
                while(q.moveToNext()){
                    field("row")
                    for(i in 0 until q.columnCount){
                        val type=q.getType(i);field(type.toString())
                        when(type){
                            Cursor.FIELD_TYPE_NULL->Unit
                            Cursor.FIELD_TYPE_INTEGER->field(q.getLong(i).toString())
                            Cursor.FIELD_TYPE_FLOAT->field(java.lang.Double.toHexString(q.getDouble(i)))
                            Cursor.FIELD_TYPE_STRING->field(q.getString(i))
                            Cursor.FIELD_TYPE_BLOB->bytes(q.getBlob(i))
                            else->error("Unsupported archive data type")
                        }
                    }
                }
            }
        }
        extra(db).forEach{field(it.type);field(it.name);field(it.sql)}
        return md.digest().joinToString(""){String.format(Locale.ROOT,"%02x",it.toInt() and 255)}
    }
    private fun checkIntegrity(d:SQLiteDatabase){
        d.rawQuery("PRAGMA integrity_check",null).use{q->check(q.moveToFirst()&&q.getString(0)=="ok"&&!q.moveToNext()){"Archive integrity check failed"}}
    }
    internal fun backup(source:SQLiteDatabase):File{
        check(source.inTransaction()&&source.version in 1..4)
        checkIntegrity(source)
        val before=digest(source)
        val destination=File(source.path+".pre-rc6-v"+source.version+"-"+before.take(16)+".db")
        fun verify(file:File){
            SQLiteDatabase.openDatabase(file.absolutePath,null,SQLiteDatabase.OPEN_READONLY).use{copy->
                checkIntegrity(copy);check(digest(copy)==before){"Archive backup fingerprint mismatch"}
            }
        }
        if(destination.exists()){verify(destination);check(digest(source)==before);return destination}
        val temporary=File(destination.parentFile,destination.name+"."+UUID.randomUUID()+".tmp")
        try{
            SQLiteDatabase.openOrCreateDatabase(temporary,null).use{copy->
                AssetPreflightRunner.clone(source,copy,tableNames(source))
                extra(source).forEach{copy.execSQL(it.sql)}
                checkIntegrity(copy);check(digest(copy)==before){"Archive backup copy differs"}
            }
            verify(temporary)
            check(digest(source)==before)
            check(temporary.renameTo(destination)){"Cannot persist private archive backup"}
            verify(destination)
            return destination
        }finally{
            if(temporary.exists())SQLiteDatabase.deleteDatabase(temporary)
        }
    }
}
