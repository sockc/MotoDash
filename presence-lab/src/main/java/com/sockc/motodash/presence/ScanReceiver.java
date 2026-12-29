package com.sockc.motodash.presence;
import android.bluetooth.le.*;
import android.content.*;
import java.util.*;
public final class ScanReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c,Intent i){
        if(!Lab.ACTION.equals(i.getAction())||i.getData()==null||!Lab.gen(c).equals(i.getData().getLastPathSegment())||!Lab.p(c).getBoolean("enabled",false)||!Lab.permitted(c))return;
        int error=i.getIntExtra(BluetoothLeScanner.EXTRA_ERROR_CODE,0);
        if(error!=0){Lab.log(c,"SCAN_ERROR "+error);return;}
        ArrayList<ScanResult> results=android.os.Build.VERSION.SDK_INT>=33?i.getParcelableArrayListExtra(BluetoothLeScanner.EXTRA_LIST_SCAN_RESULT,ScanResult.class):i.getParcelableArrayListExtra(BluetoothLeScanner.EXTRA_LIST_SCAN_RESULT);
        if(results==null)return;
        results.sort(Comparator.comparingLong(ScanResult::getTimestampNanos));
        for(ScanResult result:results){try{Lab.sample(c,result);}catch(RuntimeException e){Lab.log(c,"SAMPLE_ERROR "+e.getClass().getSimpleName());}}
    }
}
