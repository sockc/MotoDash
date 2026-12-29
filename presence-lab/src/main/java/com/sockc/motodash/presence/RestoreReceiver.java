package com.sockc.motodash.presence;
import android.bluetooth.BluetoothAdapter;
import android.content.*;
public final class RestoreReceiver extends BroadcastReceiver{
    @Override public void onReceive(Context c,Intent i){
        if(!Lab.p(c).getBoolean("enabled",false))return;
        String a=i.getAction();
        if(Intent.ACTION_BOOT_COMPLETED.equals(a))Lab.boot(c);
        else if(Intent.ACTION_MY_PACKAGE_REPLACED.equals(a)){
            Lab.register(c,"UPDATE");
            if(Lab.p(c).getBoolean("observe",false)||Lab.associated(c,Lab.p(c).getString("address","")))Lab.observe(c,"UPDATE");
        }else if(BluetoothAdapter.ACTION_STATE_CHANGED.equals(a)&&i.getIntExtra(BluetoothAdapter.EXTRA_STATE,-1)==BluetoothAdapter.STATE_ON){
            Lab.register(c,"BT_ON");if(Lab.p(c).getBoolean("observe",false))Lab.observe(c,"BT_ON");
        }
    }
}
