package com.sockc.motodash

/** Per-vehicle display preferences; these values never enter vehicle telemetry or session logic. */
internal enum class FullscreenMotionQuality(val title:String,val maxFps:Int){
    STATIC("静态",0), ECONOMY("省电",15), STANDARD("标准",30), SMOOTH("流畅",60)
}
internal enum class FullscreenChargeTheme(val title:String){
    RING("环形充能"), LIQUID("能量液面"), CELLS("矩阵电芯"), MINIMAL("极简进度")
}
internal enum class FullscreenDisplayTheme(val title:String){
    FOLLOW("跟随主题"), DARK("深色"), LIGHT("浅色")
}
internal data class FullscreenMotionOptions(
    val enabled:Boolean=true,val quality:FullscreenMotionQuality=FullscreenMotionQuality.STANDARD,
    val intensity:Int=100,val wheels:Boolean=true,val background:Boolean=true,
    val chargeTheme:FullscreenChargeTheme=FullscreenChargeTheme.RING,val theme:FullscreenDisplayTheme=FullscreenDisplayTheme.FOLLOW
)
