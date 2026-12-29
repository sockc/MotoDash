package com.sockc.motodash.presence;
import android.companion.CompanionDeviceService;
public final class PresenceCompanion extends CompanionDeviceService {
    @Override public void onDeviceAppeared(String address){Lab.appeared(this,address);}
    @Override public void onDeviceDisappeared(String address){Lab.disappeared(this,address);}
}
