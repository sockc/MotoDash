package com.sockc.motodash.presence;
import android.bluetooth.BluetoothAdapter;
import android.content.*;
public final class RestoreReceiver extends BroadcastReceiver{
    @Override public void onReceive(Context c,Intent i){
        if(!Lab.p(c).getBoolean("enabled",false))return;
        String a=i.getAction();
        if(Intent.ACTION_BOOT_COMPLETED.equals(a)){
            Lab.p(c).edit().remove("lastLog").putBoolean("latched",false).commit();Lab.policy=null;
            Lab.register(c,"BOOT");
        }else if(Intent.ACTION_MY_PACKAGE_REPLACED.equals(a))Lab.register(c,"UPDATE");
        else if(BluetoothAdapter.ACTION_STATE_CHANGED.equals(a)&&i.getIntExtra(BluetoothAdapter.EXTRA_STATE,-1)==BluetoothAdapter.STATE_ON)Lab.register(c,"BT_ON");
    }
}
