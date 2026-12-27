package com.sockc.motodash

import android.content.Context

enum class SurfaceView(val page:SurfacePage,val label:String){
    POINTER(SurfacePage.DASH,"数字指针"),CURVE(SurfacePage.DASH,"Telemetry 遥测"),
    GT(SurfacePage.DASH,"GT 运动"),CYBER(SurfacePage.DASH,"赛博朋克"),RACE(SurfacePage.DASH,"Race 超跑"),MINIMAL(SurfacePage.DASH,"极简数字"),
    RANGE_SUMMARY(SurfacePage.RANGE,"综合动态续航"),RANGE_SPEED(SurfacePage.RANGE,"各速度段续航"),RANGE_LIVE(SurfacePage.RANGE,"实时电耗分析"),RANGE_HISTORY(SurfacePage.RANGE,"历史电耗趋势"),
    TRIP_CURRENT(SurfacePage.TRIP,"本次骑行"),TRIP_CYCLE(SurfacePage.TRIP,"当前充电周期"),TRIP_TODAY(SurfacePage.TRIP,"今日骑行"),TRIP_WEEK(SurfacePage.TRIP,"近7天骑行"),
    BATTERY_LIVE(SurfacePage.BATTERY,"电池实时详情"),BATTERY_CELLS(SurfacePage.BATTERY,"单体电压分布"),BATTERY_COMPARE(SurfacePage.BATTERY,"BMS与Dash容量对比"),BATTERY_TEMP(SurfacePage.BATTERY,"电池温度与压差");
    companion object{
        fun choices(page:SurfacePage)=entries.filter{it.page==page&&it!=RANGE_SPEED}
        fun defaults(page:SurfacePage)=if(page==SurfacePage.DASH)choices(page) else choices(page).take(2)
        fun normalize(page:SurfacePage,items:List<SurfaceView>)=items.filter{it.page==page}.distinct().ifEmpty{defaults(page)}
        fun parse(page:SurfacePage,value:String?)=normalize(page,value?.split(",")?.mapNotNull{token->entries.firstOrNull{it.name==token}}.orEmpty())
        fun next(items:List<SurfaceView>,current:SurfaceView)=items[(items.indexOf(current)+1)%items.size]
    }
}
object SurfaceViewOptions{
    private fun prefs(c:Context)=c.getSharedPreferences("motodash",Context.MODE_PRIVATE)
    fun enabled(c:Context,page:SurfacePage):List<SurfaceView>{
        val p=prefs(c)
        if(page!=SurfacePage.DASH)return SurfaceView.parse(page,p.getString("aa_views_"+page.name,null)).map{if(it==SurfaceView.RANGE_SPEED)SurfaceView.RANGE_SUMMARY else it}.distinct()
        val saved=p.getString("aa_views_DASH_v18",null)
        if(saved!=null)return SurfaceView.parse(page,saved)
        return (SurfaceView.parse(page,p.getString("aa_views_DASH",null))+SurfaceView.choices(page).filter{it!=SurfaceView.POINTER&&it!=SurfaceView.CURVE}).distinct()
    }
    fun selectTheme(c:Context,target:SurfaceView){
        require(target.page==SurfacePage.DASH)
        val items=enabled(c,SurfacePage.DASH)
        if(target !in items)save(c,SurfacePage.DASH,items+target)
        SurfaceOptions.read(c).withTheme(target).saveTheme(c,true)
    }
    fun save(c:Context,page:SurfacePage,items:List<SurfaceView>){
        val valid=SurfaceView.normalize(page,items.map{if(it==SurfaceView.RANGE_SPEED)SurfaceView.RANGE_SUMMARY else it})
        prefs(c).edit().putString(if(page==SurfacePage.DASH)"aa_views_DASH_v18" else "aa_views_"+page.name,valid.joinToString(","){it.name}).apply()
        if(page==SurfacePage.DASH){
            val current=SurfaceOptions.read(c).theme
            if(current !in valid)SurfaceOptions.read(c).withTheme(valid.first()).saveTheme(c,true)
        }
    }
    fun current(c:Context,page:SurfacePage):SurfaceView{
        val items=enabled(c,page)
        val current=if(page==SurfacePage.DASH){SurfaceOptions.read(c).theme}
            else SurfaceView.entries.firstOrNull{it.name==prefs(c).getString("aa_view_"+page.name,null)}
        return (if(current==SurfaceView.RANGE_SPEED)SurfaceView.RANGE_SUMMARY else current)?.takeIf{it in items}?:items.first()
    }
    fun advance(c:Context,page:SurfacePage):Boolean{
        val current=current(c,page);val next=SurfaceView.next(enabled(c,page),current)
        if(current==next)return false
        if(page==SurfacePage.DASH)SurfaceOptions.read(c).withTheme(next).saveTheme(c,true)
        else prefs(c).edit().putString("aa_view_"+page.name,next.name).apply()
        return true
    }
}
