package com.sockc.motodash;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;

/** Resolve only the normal system front-door activity; never guess an internal entry. */
final class OfficialLaunch {
    final String component, category, detail;
    final int uid;
    private OfficialLaunch(String c,String cat,String d,int u){component=c;category=cat;detail=d;uid=u;}
    boolean valid(){return RootOps.validLauncher(component,category);}
    static OfficialLaunch resolve(Context context){
        try{
            PackageManager pm=context.getPackageManager();
            Intent launch=pm.getLaunchIntentForPackage("com.niu.cloud");
            if(launch==null)return fail("系统没有返回正常启动入口");
            ComponentName name=launch.getComponent();
            if(name==null||!"com.niu.cloud".equals(name.getPackageName())||!Intent.ACTION_MAIN.equals(launch.getAction()))return fail("入口不属于官方 MAIN 活动");
            String category=launch.hasCategory(Intent.CATEGORY_LAUNCHER)?Intent.CATEGORY_LAUNCHER:launch.hasCategory(Intent.CATEGORY_INFO)?Intent.CATEGORY_INFO:null;
            if(category==null)return fail("缺少公开 LAUNCHER/INFO 类别");
            ActivityInfo info=pm.getActivityInfo(name,0);
            if(!"com.niu.cloud".equals(info.packageName)||!info.exported||!info.enabled||info.applicationInfo==null||!info.applicationInfo.enabled||(info.permission!=null&&!info.permission.isEmpty()))return fail("入口非公开、已禁用或受组件权限保护");
            String component=name.flattenToString();
            if(!RootOps.validLauncher(component,category))return fail("组件名不符合白名单");
            return new OfficialLaunch(component,category,"component="+component+" category="+category+" exported=true enabled=true",info.applicationInfo.uid);
        }catch(PackageManager.NameNotFoundException e){return fail("正常入口不存在");}
         catch(RuntimeException e){return fail("解析失败 "+e.getClass().getSimpleName());}
    }
    private static OfficialLaunch fail(String reason){return new OfficialLaunch(null,null,reason,-1);}
}
