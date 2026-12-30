package com.sockc.motodash

/** Viewport only: never modifies or interpolates source samples. */
internal data class ChartZoomWindow(val from:Long,val to:Long){
    init{require(to>from)}
    val span:Long get()=to-from
    fun transform(bounds:ChartZoomWindow,anchor:Float,panFraction:Float,zoom:Float):ChartZoomWindow{
        if(!anchor.isFinite()||!panFraction.isFinite()||!zoom.isFinite()||zoom<=0f)return this
        val focus=anchor.coerceIn(0f,1f).toDouble()
        val nextSpan=(span.toDouble()/zoom).coerceIn((bounds.span/100).coerceAtLeast(1).toDouble(),bounds.span.toDouble()).toLong().coerceAtLeast(1)
        val focusAt=from.toDouble()+focus*span
        val nextFrom=(focusAt-(focus+panFraction.toDouble())*nextSpan).toLong().coerceIn(bounds.from,bounds.to-nextSpan)
        return ChartZoomWindow(nextFrom,nextFrom+nextSpan)
    }
}
