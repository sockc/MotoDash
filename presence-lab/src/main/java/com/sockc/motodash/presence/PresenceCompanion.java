package com.sockc.motodash.presence;
import android.companion.CompanionDeviceService;
public final class PresenceCompanion extends CompanionDeviceService {
    @Override public void onDeviceAppeared(String address){
        if(Lab.target(this,address)){Lab.log(this,"CDM_APPEARED (range, not near)");}
    }
    @Override public void onDeviceDisappeared(String address){
        if(Lab.target(this,address)){
            Lab.p(this).edit().putBoolean("latched",false).commit();Lab.policy=null;
            Lab.log(this,"CDM_DISAPPEARED rearmed");
        }
    }
}
